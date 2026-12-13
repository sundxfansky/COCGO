package main

import (
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"
)

type recipient struct {
	Owner  int    `json:"owner"`
	Device string `json:"device"`
}
type rollout struct {
	Scope   string      `json:"scope"`
	Targets []recipient `json:"targets"`
	Percent int         `json:"percent"`
	Force   bool        `json:"force"`
	Paused  bool        `json:"paused"`
}

func fullRollout() rollout { return rollout{Scope: "all", Percent: 100} }
func (s *server) validRollout(p rollout) bool {
	if p.Percent < 1 || p.Percent > 100 {
		return false
	}
	if p.Scope == "all" {
		return len(p.Targets) == 0
	}
	if p.Scope != "devices" || len(p.Targets) == 0 || len(p.Targets) > 1000 {
		return false
	}
	seen := make(map[recipient]bool)
	for _, t := range p.Targets {
		if seen[t] || !deviceIDPattern.MatchString(t.Device) {
			return false
		}
		seen[t] = true
		if _, err := s.readDevice(t.Owner, t.Device); err != nil {
			return false
		}
	}
	return true
}

func (p rollout) includes(t recipient) bool {
	if p.Paused {
		return false
	}
	// A stable cohort lets operators widen the percentage without dropping early adopters.
	h := sha256.Sum256([]byte(fmt.Sprintf("%d:%s", t.Owner, t.Device)))
	if int(binary.BigEndian.Uint32(h[:4])%100) >= p.Percent {
		return false
	}
	if p.Scope == "all" {
		return true
	}
	for _, candidate := range p.Targets {
		if candidate == t {
			return true
		}
	}
	return false
}

type offer struct {
	artifact
	Minimum int64 `json:"minimum"`
}

func selectUpdates(items []release, t recipient) map[string]offer {
	choices := map[string]offer{}
	for _, item := range items {
		if !item.Policy.includes(t) {
			continue
		}
		o := choices[item.Kind]
		if item.Version > o.Version {
			o.artifact = item.artifact
		}
		// A newer optional build must not cancel a still-active mandatory minimum.
		if item.Policy.Force {
			o.Minimum = max(o.Minimum, item.Version)
		}
		choices[item.Kind] = o
	}
	return choices
}

// One broadcast per committed change. Subscribe before reading to avoid missed publications.
type releaseEvents struct {
	mu      sync.Mutex
	changed chan struct{}
}

func (e *releaseEvents) subscribe() <-chan struct{} {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.changed == nil {
		e.changed = make(chan struct{})
	}
	return e.changed
}
func (e *releaseEvents) notify() {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.changed != nil {
		close(e.changed)
		e.changed = nil
	}
}

func (s *server) editRelease(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	var p rollout
	if json.NewDecoder(r.Body).Decode(&p) != nil || !s.validRollout(p) {
		releaseError(w, 400, "发布范围、设备或比例无效")
		return
	}
	policy, _ := json.Marshal(p)
	result, err := s.db.Exec(`UPDATE releases SET policy=? WHERE kind=? AND version=?`, string(policy), r.PathValue("kind"), r.PathValue("version"))
	if err != nil {
		releaseError(w, 500, "保存发布策略失败")
		return
	}
	if n, _ := result.RowsAffected(); n != 1 {
		releaseError(w, 404, "版本不存在")
		return
	}
	s.updates.notify()
	jsonOut(w, 200, p)
}

type report struct {
	JAR    int64  `json:"jar"`
	APK    int64  `json:"apk"`
	Status string `json:"status"`
}
type deviceReport struct {
	recipient
	report
	Name   string `json:"name"`
	Seen   int64  `json:"seen"`
	Online bool   `json:"online"`
}

func (s *server) releaseDashboard(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	items, err := s.releases()
	if err != nil {
		releaseError(w, 500, "读取版本失败")
		return
	}
	rows, err := s.db.Query(`SELECT d.user_id,d.id,d.name,COALESCE(u.jar,0),COALESCE(u.apk,0),COALESCE(u.status,''),COALESCE(u.seen,0) FROM devices d LEFT JOIN update_reports u ON u.owner=d.user_id AND u.device=d.id ORDER BY 7 DESC,d.user_id,d.id`)
	if err != nil {
		releaseError(w, 500, "读取设备失败")
		return
	}
	defer rows.Close()
	devices := []deviceReport{}
	for rows.Next() {
		var d deviceReport
		if err = rows.Scan(&d.Owner, &d.Device, &d.Name, &d.JAR, &d.APK, &d.Status, &d.Seen); err != nil {
			releaseError(w, 500, "读取设备失败")
			return
		}
		d.Online = d.Seen >= time.Now().Unix()-90
		devices = append(devices, d)
	}
	if rows.Err() != nil {
		releaseError(w, 500, "读取设备失败")
		return
	}
	_, keyError := updateKey()
	jsonOut(w, 200, map[string]any{"devices": devices, "releases": items, "keyConfigured": keyError == nil})
}

func (s *server) authenticatedDevice(w http.ResponseWriter, r *http.Request) (recipient, bool) {
	owner, ok := s.auth(r)
	if !ok {
		releaseError(w, 401, "unauthorized")
		return recipient{}, false
	}
	t := recipient{owner, r.PathValue("device")}
	if _, err := s.readDevice(owner, t.Device); err != nil {
		releaseError(w, 404, "unknown device")
		return t, false
	}
	// Existing legacy credentials retain the old full-release endpoint only.
	token := bearer(r)
	if strings.HasPrefix(token, "v2.device.") {
		hash := tokenHash(token)
		if r.Method == http.MethodPost {
			if _, err := s.db.Exec(`UPDATE sessions SET update_device=? WHERE token_hash=? AND update_device IS NULL`, t.Device, hash); err != nil {
				releaseError(w, 500, "session binding failed")
				return t, false
			}
		}
		var bound string
		if s.db.QueryRow(`SELECT update_device FROM sessions WHERE token_hash=?`, hash).Scan(&bound) != nil || bound != t.Device {
			releaseError(w, 403, "请为此设备生成独立 Token")
			return t, false
		}
	} else if !strings.HasPrefix(token, "v2.browser.") {
		releaseError(w, 403, "请重新生成设备 Token")
		return t, false
	}
	return t, true
}

func (s *server) watchUpdates(w http.ResponseWriter, r *http.Request) {
	t, ok := s.authenticatedDevice(w, r)
	if !ok {
		return
	}
	var input struct {
		report
		Cursor string `json:"cursor"`
	}
	if json.NewDecoder(r.Body).Decode(&input) != nil || input.JAR < 0 || input.APK < 0 || len(input.Status) > 256 || len(input.Cursor) > 64 {
		releaseError(w, 400, "invalid report")
		return
	}
	if _, err := s.db.Exec(`INSERT INTO update_reports VALUES(?,?,?,?,?,?) ON CONFLICT(owner,device) DO UPDATE SET jar=excluded.jar,apk=excluded.apk,status=excluded.status,seen=excluded.seen`, t.Owner, t.Device, input.JAR, input.APK, input.Status, time.Now().Unix()); err != nil {
		releaseError(w, 500, "report failed")
		return
	}
	changed := s.updates.subscribe()
	for i := 0; i < 2; i++ {
		items, err := s.releases()
		if err != nil {
			releaseError(w, 500, "read failed")
			return
		}
		offers := selectUpdates(items, t)
		data, _ := json.Marshal(offers)
		digest := sha256.Sum256(data)
		cursor := hex.EncodeToString(digest[:])
		if i == 1 || input.Cursor != cursor {
			jsonOut(w, 200, map[string]any{"cursor": cursor, "offers": offers})
			return
		}
		// A held HTTP response works through the existing reverse proxy, including after reconnects.
		select {
		case <-r.Context().Done():
			return
		case <-changed:
		case <-time.After(25 * time.Second):
		}
		if _, ok = s.authenticatedDevice(w, r); !ok {
			return
		}
	}
}
func (s *server) downloadUpdate(w http.ResponseWriter, r *http.Request) {
	t, ok := s.authenticatedDevice(w, r)
	if !ok {
		return
	}
	items, err := s.releases()
	if err != nil {
		releaseError(w, 500, "read failed")
		return
	}
	choice, ok := selectUpdates(items, t)[r.PathValue("kind")]
	if !ok || strconv.FormatInt(choice.Version, 10) != r.PathValue("version") {
		releaseError(w, 404, "release unavailable")
		return
	}
	s.streamArtifact(w, r, choice.artifact)
}
