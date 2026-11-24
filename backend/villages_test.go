package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"testing"
)

func TestVillageSnapshotsAreScopedAndDoNotChangeConfiguration(t *testing.T) {
	instance := testServer(t)
	token := initializeTestServer(t, instance)
	if _, err := instance.db.Exec(`INSERT INTO users(id,email,password_hash,verified) VALUES(2,'second@example.com','unused',1)`); err != nil {
		t.Fatal(err)
	}
	other := instance.token(2)
	registerTestDevice(t, instance, token, "phone", "Phone")
	registerTestDevice(t, instance, other, "phone", "Other phone")
	const collection = "/api/v1/devices/phone/villages"
	path := collection + "/global/1"
	do := func(method, path, auth string, payload any, expected int) []byte {
		t.Helper()
		response := callAPI(t, instance, method, path, auth, payload)
		if response.Code != expected {
			t.Fatalf("%s %s: got %d, want %d. %s", method, path, response.Code, expected, response.Body.String())
		}
		return response.Body.Bytes()
	}
	snapshot := json.RawMessage(`{"tag":"#TEST123","townHall":17,"items":[{"group":"buildings","id":1000001,"level":17,"count":1},{"group":"skins2","id":52000077,"count":1}]}`)
	do(http.MethodGet, path, token, nil, http.StatusNotFound)
	do(http.MethodPut, path, "", snapshot, http.StatusUnauthorized)
	do(http.MethodPut, path, token, snapshot, http.StatusOK)
	do(http.MethodPut, collection+"/cn/2", token, snapshot, http.StatusOK)
	do(http.MethodPut, path, token, json.RawMessage(`{"townHall":99,"items":[],"session":"private"}`), http.StatusBadRequest)
	do(http.MethodGet, path, other, nil, http.StatusNotFound)
	do(http.MethodGet, collection+"/global/0", token, nil, http.StatusNotFound)

	var selected villageSnapshot
	if err := json.Unmarshal(do(http.MethodGet, path, token, nil, http.StatusOK), &selected); err != nil ||
		selected.TownHall != 17 || len(selected.Items) != 1 {
		t.Fatalf("unexpected snapshot: %+v (%v)", selected, err)
	}
	var list struct{ Exports []villageSlot }
	if err := json.Unmarshal(do(http.MethodGet, collection, token, nil, http.StatusOK), &list); err != nil ||
		len(list.Exports) != 2 || list.Exports[0].UpdatedAt < list.Exports[1].UpdatedAt ||
		list.Exports[0].Tag != "#TEST123" || list.Exports[0].UpdatedAt <= 0 {
		t.Fatalf("unexpected list: %+v (%v)", list, err)
	}
	if err := json.Unmarshal(do(http.MethodGet, collection, other, nil, http.StatusOK), &list); err != nil || len(list.Exports) != 0 {
		t.Fatalf("unexpected other owner's list: %+v (%v)", list, err)
	}
	testDeviceVersion(t, instance, token, "phone", 0)
}

func TestVillageSwitchSnapshotsKeepLatestPerRegionAndTag(t *testing.T) {
	instance := testServer(t)
	token := initializeTestServer(t, instance)
	registerTestDevice(t, instance, token, "switch-phone", "Phone")
	const collection = "/api/v1/devices/switch-phone/villages"
	put := func(path, tag string, timestamp, level int) {
		t.Helper()
		snapshot := json.RawMessage(fmt.Sprintf(`{"tag":%q,"timestamp":%d,"townHall":%d,"items":[{"group":"buildings","id":1000001,"level":%d,"count":1}]}`, tag, timestamp, level, level))
		if response := callAPI(t, instance, http.MethodPut, collection+path, token, snapshot); response.Code != http.StatusOK {
			t.Fatal(response.Body.String())
		}
	}
	const capture = 1792812432
	put("/global/1", "#SWITCH", capture, 17)
	put("/global/2", "#switch", capture+30, 18)
	put("/global/1", "#SWITCH", capture+5, 17)
	put("/global/2", "#SWITCH", capture+10, 16)
	var count int
	if err := instance.db.QueryRow(`SELECT COUNT(*) FROM device_villages WHERE device_id='switch-phone'`).Scan(&count); err != nil || count != 1 {
		t.Fatalf("automatic snapshot count = %d, error %v", count, err)
	}

	// The older manual import can be read by ID and does not duplicate the automatic row.
	input := json.RawMessage(fmt.Sprintf(`{"tag":"#SWITCH","timestamp":%d,"buildings":[{"data":1000001,"lvl":17}]}`, capture+15))
	if response := callAPI(t, instance, http.MethodPost, collection+"/imports", token, input); response.Code != http.StatusOK {
		t.Fatal(response.Body.String())
	}
	list := func() []villageSlot {
		t.Helper()
		response := callAPI(t, instance, http.MethodGet, collection, token, nil)
		var body struct{ Exports []villageSlot }
		if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &body) != nil {
			t.Fatal(response.Body.String())
		}
		return body.Exports
	}
	if slots := list(); len(slots) != 1 || slots[0].Account != 2 || slots[0].Work.TownHall != 18 {
		t.Fatalf("unexpected consolidated list: %+v", slots)
	}
	put("/cn/3", "#SWITCH", capture+40, 19)
	if slots := list(); len(slots) != 3 || slots[0].Region != "cn" || slots[1].Region != "global" || slots[2].Region != "" {
		t.Fatalf("same tag on distinct regions must remain separate: %+v", slots)
	}
}
