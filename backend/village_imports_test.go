package main

import (
	"encoding/json"
	"net/http"
	"testing"
)

func TestManualVillageImportsUpdateByTagAndSortAlongsideLegacyExports(t *testing.T) {
	instance := testServer(t)
	token := initializeTestServer(t, instance)
	registerTestDevice(t, instance, token, "village-phone", "Phone")
	registerTestDevice(t, instance, token, "other-phone", "Other phone")
	const list = "/api/v1/devices/village-phone/villages"
	const imports = list + "/imports"
	if _, err := instance.db.Exec(`
		INSERT INTO device_villages(user_id,device_id,region,account,payload) VALUES(1,'village-phone','global',1,?)
	`, `{"tag":"#OLD","townHall":12,"timestamp":1700000000,"items":[{"group":"buildings","id":1000001,"count":1,"level":12},{"group":"sceneries","id":60000001,"count":1}]}`); err != nil {
		t.Fatal(err)
	}
	call := func(method, path string, input any, expected int) []byte {
		t.Helper()
		response := callAPI(t, instance, method, path, token, input)
		if response.Code != expected {
			t.Fatalf("%s %s: got %d, want %d (%s)", method, path, response.Code, expected, response.Body)
		}
		return response.Body.Bytes()
	}
	call(http.MethodPost, imports, json.RawMessage(`{"hello":"world"}`), http.StatusBadRequest)
	call(http.MethodPost, imports+"?region=cn", json.RawMessage(`{"tag":"#new","buildings":[{"data":"1000001","lvl":"17"}]}`), http.StatusOK)
	call(http.MethodPost, imports, json.RawMessage(`{"tag":"#NEW","buildings":[{"data":1000001,"lvl":18},{"data":1000097,"types":[{"data":103000011,"modules":[{"data":102000033,"lvl":0}]}]}],"skins":[52000077],"session":"excluded"}`), http.StatusOK)

	var summary struct{ Exports []villageSlot }
	if err := json.Unmarshal(call(http.MethodGet, list, nil, http.StatusOK), &summary); err != nil ||
		len(summary.Exports) != 2 || summary.Exports[0].ImportID != "tag-NEW" || summary.Exports[0].Region != "cn" ||
		summary.Exports[0].Work == nil || summary.Exports[0].Work.TownHall != 18 || len(summary.Exports[0].Work.Items) != 0 ||
		summary.Exports[1].UpdatedAt != 1700000000000 {
		t.Fatalf("unexpected village list: %+v (%v)", summary, err)
	}
	var snapshot villageSnapshot
	if err := json.Unmarshal(call(http.MethodGet, list+"/global/1", nil, http.StatusOK), &snapshot); err != nil ||
		len(snapshot.Items) != 1 || snapshot.Items[0].Group != "buildings" {
		t.Fatalf("unexpected legacy snapshot: %+v (%v)", snapshot, err)
	}
	if err := json.Unmarshal(call(http.MethodGet, imports+"/tag-NEW", nil, http.StatusOK), &snapshot); err != nil ||
		snapshot.TownHall != 18 || len(snapshot.Items) != 4 || snapshot.Items[3].Parent != 103000011 ||
		snapshot.Items[3].Level == nil || *snapshot.Items[3].Level != 0 {
		t.Fatalf("unexpected import: %+v (%v)", snapshot, err)
	}
	call(http.MethodGet, "/api/v1/devices/other-phone/villages/imports/tag-NEW", nil, http.StatusNotFound)
}
