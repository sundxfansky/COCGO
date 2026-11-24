package main

import (
	"cmp"
	"database/sql"
	"encoding/json"
	"io"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"
)

type villageSlot struct {
	Region    string              `json:"region,omitempty"`
	Account   int                 `json:"account,omitempty"`
	ImportID  string              `json:"importId,omitempty"`
	Tag       string              `json:"tag,omitempty"`
	UpdatedAt int64               `json:"updatedAt"`
	Work      *villageWorkSummary `json:"work,omitempty"`
}

type villageWorkSummary struct {
	Timestamp int64            `json:"timestamp,omitempty"`
	TownHall  int              `json:"townHall,omitempty"`
	Items     []villageItem    `json:"items"`
	Boosts    map[string]int64 `json:"boosts,omitempty"`
}

type villageSnapshot struct {
	Region      string           `json:"region,omitempty"`
	Tag         string           `json:"tag,omitempty"`
	Timestamp   int64            `json:"timestamp,omitempty"`
	TownHall    int              `json:"townHall,omitempty"`
	BuilderHall int              `json:"builderHall,omitempty"`
	Items       []villageItem    `json:"items"`
	Boosts      map[string]int64 `json:"boosts,omitempty"`
}

type villageItem struct {
	Group           string `json:"group"`
	ID              int32  `json:"id"`
	Count           int    `json:"count"`
	Level           *int   `json:"level,omitempty"`
	Seconds         int64  `json:"seconds,omitempty"`
	Weapon          int    `json:"weapon,omitempty"`
	GearUp          int    `json:"gearUp,omitempty"`
	Cooldown        int64  `json:"cooldown,omitempty"`
	Parent          int32  `json:"parent,omitempty"`
	HelperSeconds   int64  `json:"helperSeconds,omitempty"`
	HelperRecurring bool   `json:"helperRecurring,omitempty"`
	Extra           bool   `json:"extra,omitempty"`
}

func (s *server) listVillages(w http.ResponseWriter, r *http.Request) {
	owner, device, ok := s.authorizeDevice(w, r)
	if !ok {
		return
	}
	rows, err := s.db.QueryContext(r.Context(), `
		SELECT region, account, '', payload,
			COALESCE(NULLIF(updated_at, 0), json_extract(payload, '$.timestamp') * 1000, 0) AS modified
		FROM device_villages WHERE user_id=? AND device_id=?
		UNION ALL
		SELECT '', 0, id, payload, updated_at
		FROM device_village_imports WHERE user_id=? AND device_id=?
		ORDER BY modified DESC, account, region`, owner, device, owner, device)
	if err != nil {
		jsonOut(w, http.StatusInternalServerError, map[string]string{"error": "无法读取村庄列表"})
		return
	}
	defer rows.Close()
	slots := []villageSlot{}
	for rows.Next() {
		var slot villageSlot
		var payload []byte
		if err := rows.Scan(&slot.Region, &slot.Account, &slot.ImportID, &payload, &slot.UpdatedAt); err != nil {
			jsonOut(w, http.StatusInternalServerError, map[string]string{"error": "无法读取村庄列表"})
			return
		}
		var snapshot villageSnapshot
		if json.Unmarshal(payload, &snapshot) == nil {
			slot.Tag = snapshot.Tag
			if slot.ImportID != "" {
				slot.Region = snapshot.Region
			}
			slot.Work = snapshot.workSummary()
		}
		slots = append(slots, slot)
	}
	if rows.Err() != nil {
		jsonOut(w, http.StatusInternalServerError, map[string]string{"error": "无法读取村庄列表"})
		return
	}
	jsonOut(w, http.StatusOK, map[string]any{"exports": latestVillageSlots(slots)})
}

func (s *server) deviceVillage(w http.ResponseWriter, r *http.Request) {
	owner, device, ok := s.authorizeDevice(w, r)
	if !ok {
		return
	}
	region, key := r.PathValue("region"), r.PathValue("account")
	account, err := strconv.Atoi(key)
	if !validVillageRegion(region) || err != nil || account < 1 || account > 10000 || key != strconv.Itoa(account) {
		jsonOut(w, http.StatusNotFound, map[string]string{"error": "游戏账号或区服无效"})
		return
	}
	if r.Method == http.MethodGet {
		var payload []byte
		err := s.db.QueryRowContext(r.Context(), `
			SELECT payload FROM device_villages WHERE user_id=? AND device_id=? AND region=? AND account=?`,
			owner, device, region, account).Scan(&payload)
		respondVillageSnapshot(w, payload, err, "这个账号还没有发布村庄数据")
		return
	}

	// Persist the display format only. Village uploads are independent of configuration revisions.
	var snapshot villageSnapshot
	decoder := json.NewDecoder(r.Body)
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(&snapshot); err != nil || decoder.Decode(&struct{}{}) != io.EOF || !snapshot.valid() {
		jsonOut(w, http.StatusBadRequest, map[string]string{"error": "村庄数据格式无效"})
		return
	}
	snapshot.retainUpgradeItems()
	snapshot.Region = region
	if err := s.saveAutomaticVillage(r, owner, device, region, account, snapshot); err != nil {
		jsonOut(w, http.StatusInternalServerError, map[string]string{"error": "无法保存村庄数据"})
		return
	}
	jsonOut(w, http.StatusOK, map[string]bool{"saved": true})
}

const villageCaptureSQL = "COALESCE(NULLIF(json_extract(payload, '$.timestamp'), 0) * 1000, NULLIF(updated_at, 0), 0)"

func villageCapturedAt(snapshot villageSnapshot, updated int64) int64 {
	if snapshot.Timestamp > 0 {
		return snapshot.Timestamp * 1000
	}
	return updated
}

func (s *server) saveAutomaticVillage(r *http.Request, owner int, device, region string, account int, snapshot villageSnapshot) error {
	payload, err := json.Marshal(snapshot)
	if err != nil {
		return err
	}
	ctx := r.Context()
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	updated := time.Now().UnixMilli()
	captured := villageCapturedAt(snapshot, updated)
	if snapshot.Tag != "" {
		// A delayed upload must not bring back an older snapshot under a different account slot.
		var latest int64
		if err := tx.QueryRowContext(ctx, `
			SELECT COALESCE(MAX(`+villageCaptureSQL+`), 0)
			FROM device_villages WHERE user_id=? AND device_id=? AND region=?
			AND UPPER(json_extract(payload, '$.tag'))=?`,
			owner, device, region, strings.ToUpper(snapshot.Tag)).Scan(&latest); err != nil {
			return err
		}
		if latest > 0 && latest >= captured {
			return nil
		}
	}
	result, err := tx.ExecContext(ctx, `
		INSERT INTO device_villages(user_id, device_id, region, account, payload, updated_at) VALUES(?,?,?,?,?,?)
		ON CONFLICT(user_id, device_id, region, account) DO UPDATE
		SET payload=excluded.payload, updated_at=excluded.updated_at
		WHERE `+villageCaptureSQL+` < ?`,
		owner, device, region, account, string(payload), updated, captured)
	if err != nil {
		return err
	}
	written, err := result.RowsAffected()
	if err != nil {
		return err
	}
	if written > 0 && snapshot.Tag != "" {
		if _, err := tx.ExecContext(ctx, `
			DELETE FROM device_villages WHERE user_id=? AND device_id=? AND region=?
			AND account<>? AND UPPER(json_extract(payload, '$.tag'))=?`,
			owner, device, region, account, strings.ToUpper(snapshot.Tag)); err != nil {
			return err
		}
	}
	return tx.Commit()
}

func latestVillageSlots(slots []villageSlot) []villageSlot {
	capture := func(slot villageSlot) int64 {
		if slot.Work != nil && slot.Work.Timestamp > 0 {
			return slot.Work.Timestamp * 1000
		}
		return slot.UpdatedAt
	}
	for i := range slots {
		slots[i].Tag = strings.ToUpper(slots[i].Tag)
	}
	regions := map[string]string{}
	for _, slot := range slots {
		if slot.Tag == "" || slot.Region == "" {
			continue
		}
		switch current, known := regions[slot.Tag]; {
		case !known:
			regions[slot.Tag] = slot.Region
		case current != slot.Region:
			regions[slot.Tag] = ""
		}
	}
	for i := range slots {
		if slots[i].Region == "" {
			slots[i].Region = regions[slots[i].Tag]
		}
	}
	slices.SortStableFunc(slots, func(a, b villageSlot) int {
		if order := cmp.Compare(capture(b), capture(a)); order != 0 {
			return order
		}
		return cmp.Compare(b.UpdatedAt, a.UpdatedAt)
	})
	seen := map[[2]string]bool{}
	return slices.DeleteFunc(slots, func(slot villageSlot) bool {
		if slot.Tag == "" {
			return false
		}
		key := [2]string{slot.Region, slot.Tag}
		if seen[key] {
			return true
		}
		seen[key] = true
		return false
	})
}

func (snapshot villageSnapshot) valid() bool {
	if (snapshot.Region != "" && !validVillageRegion(snapshot.Region)) || len(snapshot.Items) == 0 || len(snapshot.Items) > 4000 ||
		(snapshot.TownHall == 0 && snapshot.BuilderHall == 0) ||
		snapshot.TownHall < 0 || snapshot.TownHall > 100 || snapshot.BuilderHall < 0 || snapshot.BuilderHall > 100 ||
		(snapshot.Timestamp != 0 && (snapshot.Timestamp < 1420070400 || snapshot.Timestamp > 4102444800)) ||
		(snapshot.Tag != "" && !validVillageTag(snapshot.Tag)) || len(snapshot.Boosts) > len(villageBoostKeys) {
		return false
	}
	for _, item := range snapshot.Items {
		if item.ID <= 0 || item.Count < 1 || item.Count > 10000 || !validVillageGroup(item.Group) ||
			(item.Level != nil && (*item.Level < 0 || *item.Level > 1000)) ||
			item.Seconds < 0 || item.Seconds > villageMaxSeconds || item.Cooldown < 0 || item.Cooldown > villageMaxSeconds || item.HelperSeconds < 0 || item.HelperSeconds > villageMaxSeconds ||
			item.Weapon < 0 || item.Weapon > 100 || item.GearUp < 0 || item.GearUp > 100 || item.Parent < 0 {
			return false
		}
	}
	for key, seconds := range snapshot.Boosts {
		switch key {
		case "builder_boost", "builder_consumable", "lab_boost", "lab_consumable", "pet_boost", "clocktower_boost", "clocktower_cooldown", "helper_cooldown":
			if seconds < 1 || seconds > villageMaxSeconds {
				return false
			}
		default:
			return false
		}
	}
	return true
}

func validVillageGroup(group string) bool {
	if slices.Contains(villageExportGroups, group) {
		return true
	}
	// Accept snapshots from older clients that still send collectibles.
	switch group {
	case "decos", "obstacles", "house_parts", "skins", "sceneries", "decos2", "obstacles2", "skins2", "sceneries2":
		return true
	}
	return false
}

func (snapshot *villageSnapshot) retainUpgradeItems() {
	snapshot.Items = slices.DeleteFunc(snapshot.Items, func(item villageItem) bool {
		return !slices.Contains(villageExportGroups, item.Group)
	})
}

func respondVillageSnapshot(w http.ResponseWriter, payload []byte, err error, missing string) {
	if err == sql.ErrNoRows {
		jsonOut(w, http.StatusNotFound, map[string]string{"error": missing})
		return
	}
	var snapshot villageSnapshot
	if err != nil || json.Unmarshal(payload, &snapshot) != nil {
		jsonOut(w, http.StatusInternalServerError, map[string]string{"error": "无法读取村庄数据"})
		return
	}
	snapshot.retainUpgradeItems()
	jsonOut(w, http.StatusOK, snapshot)
}

func validVillageTag(tag string) bool {
	if len(tag) < 3 || len(tag) > 17 || tag[0] != '#' {
		return false
	}
	for _, char := range tag[1:] {
		if !(char >= 'A' && char <= 'Z' || char >= 'a' && char <= 'z' || char >= '0' && char <= '9') {
			return false
		}
	}
	return true
}

func validVillageRegion(region string) bool {
	return region == "cn" || region == "global"
}

func (snapshot villageSnapshot) workSummary() *villageWorkSummary {
	summary := &villageWorkSummary{
		TownHall: snapshot.TownHall, Timestamp: snapshot.Timestamp, Boosts: snapshot.Boosts,
		Items: []villageItem{},
	}
	for _, item := range snapshot.Items {
		switch item.Group {
		case "helpers":
			summary.Items = append(summary.Items, item)
		case "buildings", "traps", "heroes", "guardians", "units", "spells", "siege_machines":
			if item.Seconds > 0 || (item.Group == "buildings" && (item.ID == 1000007 || item.ID == 1000015 || item.ID == 1000064)) {
				summary.Items = append(summary.Items, item)
			}
		}
	}
	return summary
}
