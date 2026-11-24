package main

import (
	"bytes"
	"crypto/sha256"
	"database/sql"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var villageImportID = regexp.MustCompile(`^(tag-[A-Z0-9]{2,16}|data-[a-f0-9]{64})$`)

func (s *server) importVillage(w http.ResponseWriter, r *http.Request) {
	owner, device, ok := s.authorizeDevice(w, r)
	if !ok {
		return
	}
	raw, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 1_000_000))
	if err != nil {
		jsonOut(w, http.StatusBadRequest, map[string]string{"error": "无法读取游戏 JSON，大小上限为 1 MB"})
		return
	}
	snapshot, err := parseVillageExport(raw)
	if err != nil {
		jsonOut(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
		return
	}
	region := r.URL.Query().Get("region")
	if region != "" && !validVillageRegion(region) {
		jsonOut(w, http.StatusBadRequest, map[string]string{"error": "游戏区服无效"})
		return
	}
	id := "tag-" + strings.TrimPrefix(strings.ToUpper(snapshot.Tag), "#")
	if snapshot.Tag == "" {
		// Hash the snapshot before adding the optional region so relabeling won't create a duplicate.
		data, err := json.Marshal(snapshot)
		if err != nil {
			jsonOut(w, http.StatusInternalServerError, map[string]string{"error": "无法保存村庄导入"})
			return
		}
		id = fmt.Sprintf("data-%x", sha256.Sum256(data))
	}
	snapshot.Region = region
	payload, err := json.Marshal(snapshot)
	updated := time.Now().UnixMilli()
	if err == nil {
		err = s.db.QueryRowContext(r.Context(), `
			INSERT INTO device_village_imports(user_id, device_id, id, payload, updated_at) VALUES(?,?,?,?,?)
			ON CONFLICT(user_id,device_id,id) DO UPDATE SET
				payload=CASE WHEN json_extract(excluded.payload, '$.region') IS NULL
					AND json_extract(payload, '$.region') IS NOT NULL
					THEN json_set(excluded.payload, '$.region', json_extract(payload, '$.region'))
					ELSE excluded.payload END,
				updated_at=excluded.updated_at
			WHERE `+villageCaptureSQL+` <= ?
			RETURNING COALESCE(json_extract(payload, '$.region'), '')`,
			owner, device, id, string(payload), updated, villageCapturedAt(snapshot, updated)).Scan(&region)
	}
	if err == sql.ErrNoRows {
		// A stale import returns the saved record so the caller can keep using its existing ID.
		err = s.db.QueryRowContext(r.Context(), `
			SELECT payload, updated_at FROM device_village_imports WHERE user_id=? AND device_id=? AND id=?`,
			owner, device, id).Scan(&payload, &updated)
		if err == nil {
			err = json.Unmarshal(payload, &snapshot)
			region = snapshot.Region
		}
	}
	if err != nil {
		jsonOut(w, http.StatusInternalServerError, map[string]string{"error": "无法保存村庄导入"})
		return
	}
	jsonOut(w, http.StatusOK, villageSlot{ImportID: id, Tag: snapshot.Tag, UpdatedAt: updated, Region: region, Work: snapshot.workSummary()})
}

func (s *server) getVillageImport(w http.ResponseWriter, r *http.Request) {
	owner, device, ok := s.authorizeDevice(w, r)
	if !ok {
		return
	}
	id := r.PathValue("id")
	if !villageImportID.MatchString(id) {
		jsonOut(w, http.StatusNotFound, map[string]string{"error": "找不到这份村庄记录"})
		return
	}
	var payload []byte
	err := s.db.QueryRowContext(r.Context(), `
		SELECT payload FROM device_village_imports WHERE user_id=? AND device_id=? AND id=?`, owner, device, id).Scan(&payload)
	respondVillageSnapshot(w, payload, err, "找不到这份村庄记录")
}

var villageExportGroups = []string{
	"buildings", "traps", "units", "siege_machines", "heroes", "spells", "pets", "equipment",
	"helpers", "guardians", "buildings2", "traps2", "units2", "heroes2",
}

var villageBoostKeys = []string{
	"builder_boost", "builder_consumable", "lab_boost", "lab_consumable", "pet_boost", "clocktower_boost", "clocktower_cooldown", "helper_cooldown",
}

const villageMaxSeconds = 316224000

// Accept the same export groups and numeric strings as the Android host parser.
func parseVillageExport(raw []byte) (villageSnapshot, error) {
	var result villageSnapshot
	var root map[string]any
	decoder := json.NewDecoder(bytes.NewReader(bytes.TrimPrefix(raw, []byte("\xef\xbb\xbf"))))
	decoder.UseNumber()
	if err := decoder.Decode(&root); err != nil || root == nil || decoder.Decode(&struct{}{}) != io.EOF {
		return result, fmt.Errorf("游戏 JSON 格式无效")
	}
	if tag, ok := root["tag"].(string); ok && validVillageTag(strings.TrimSpace(tag)) {
		result.Tag = strings.TrimSpace(tag)
	}
	result.Timestamp = villageNumber(root["timestamp"], 1420070400, 4102444800)
	appendItem := func(group string, value any, parent int32) villageItem {
		item := exportVillageItem(group, value, parent)
		if item.ID != 0 {
			result.Items = append(result.Items, item)
		}
		return item
	}
	for _, group := range villageExportGroups {
		for _, value := range villageArray(root[group]) {
			item := appendItem(group, value, 0)
			if item.ID == 0 || (group != "buildings" && group != "buildings2") {
				continue
			}
			if level := item.Level; level != nil && *level >= 1 && *level <= 100 {
				if group == "buildings" && item.ID == 1000001 && result.TownHall == 0 {
					result.TownHall = *level
				}
				if group == "buildings2" && item.ID == 1000034 && result.BuilderHall == 0 {
					result.BuilderHall = *level
				}
			}
			fields, _ := value.(map[string]any)
			for _, variant := range villageArray(fields["types"]) {
				defense := appendItem(group, variant, item.ID)
				if defense.ID == 0 {
					continue
				}
				variantFields, _ := variant.(map[string]any)
				for _, module := range villageArray(variantFields["modules"]) {
					appendItem(group, module, defense.ID)
				}
			}
		}
	}
	if len(result.Items) > 4000 {
		return villageSnapshot{}, fmt.Errorf("游戏 JSON 条目过多")
	}
	if result.TownHall == 0 && result.BuilderHall == 0 {
		return villageSnapshot{}, fmt.Errorf("游戏 JSON 缺少有效的大本营或建筑大师大本营数据")
	}
	if boosts, ok := root["boosts"].(map[string]any); ok {
		result.Boosts = make(map[string]int64)
		for _, key := range villageBoostKeys {
			if duration := villageNumber(boosts[key], 1, villageMaxSeconds); duration > 0 {
				result.Boosts[key] = duration
			}
		}
	}
	return result, nil
}

func exportVillageItem(group string, value any, parent int32) villageItem {
	fields, ok := value.(map[string]any)
	if ok {
		value = fields["data"]
	}
	item := villageItem{
		Group: group, ID: int32(villageNumber(value, 1, 2147483647)), Parent: parent,
		Count:    max(1, int(villageNumber(fields["cnt"], 1, 10000))),
		Seconds:  villageNumber(fields["timer"], 1, villageMaxSeconds),
		Cooldown: villageNumber(fields["helper_cooldown"], 1, villageMaxSeconds),
		Weapon:   int(villageNumber(fields["weapon"], 1, 100)), GearUp: int(villageNumber(fields["gear_up"], 1, 100)),
	}
	item.HelperSeconds = villageNumber(fields["helper_timer"], 1, villageMaxSeconds)
	recurring, exists := fields["helper_recurrent"]
	if !exists {
		recurring = fields["recurrent_helper"]
	}
	item.HelperRecurring = villageTrue(recurring)
	item.Extra = villageTrue(fields["extra"])
	if level := villageNumber(fields["lvl"], -1, 1000); level >= 0 {
		number := int(level)
		item.Level = &number
	}
	return item
}

func villageArray(value any) []any {
	values, _ := value.([]any)
	return values
}

func villageNumber(value any, minimum, maximum int64) int64 {
	var raw string
	switch number := value.(type) {
	case string:
		raw = number
	case json.Number:
		raw = number.String()
	}
	if number, err := strconv.ParseInt(raw, 10, 64); err == nil && number >= minimum && number <= maximum {
		return number
	}
	return min(0, minimum)
}

func villageTrue(value any) bool {
	switch value := value.(type) {
	case bool:
		return value
	case string:
		return strings.EqualFold(value, "true")
	default:
		return false
	}
}
