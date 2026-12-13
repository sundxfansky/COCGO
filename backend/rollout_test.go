package main

import (
	"archive/zip"
	"bytes"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"mime/multipart"
	"net/http/httptest"
	"testing"
	"time"
)

func uploadBundle(t *testing.T, s *server, token string, key *rsa.PrivateKey, name string, body []byte, p rollout) *httptest.ResponseRecorder {
	t.Helper()
	digest := sha256.Sum256(append([]byte(name+"\x00"), body...))
	sig, err := rsa.SignPKCS1v15(rand.Reader, key, crypto.SHA256, digest[:])
	if err != nil {
		t.Fatal(err)
	}
	var form bytes.Buffer
	w := multipart.NewWriter(&form)
	data, _ := json.Marshal(p)
	w.WriteField("policy", string(data))
	part, _ := w.CreateFormFile("bundle", "update.zip")
	archive := zip.NewWriter(part)
	for file, content := range map[string][]byte{name: body, name + ".sig": sig} {
		entry, err := archive.CreateHeader(&zip.FileHeader{Name: file, Method: zip.Store})
		if err != nil {
			t.Fatal(err)
		}
		entry.Write(content)
	}
	archive.Close()
	w.Close()
	req := httptest.NewRequest("POST", "/api/v1/releases", &form)
	req.Header.Set("Content-Type", w.FormDataContentType())
	req.Header.Set("Authorization", "Bearer "+token)
	result := httptest.NewRecorder()
	s.routes().ServeHTTP(result, req)
	return result
}

func TestTargetedReleaseWatchAndStatistics(t *testing.T) {
	s := testServer(t)
	admin := initializeTestServer(t, s)
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	pub, _ := x509.MarshalPKIXPublicKey(&key.PublicKey)
	t.Setenv("PLUGIN_PUBLIC_KEY", base64.StdEncoding.EncodeToString(pub))
	if _, err = s.db.Exec(`INSERT INTO users(id,email,password_hash,verified) VALUES(2,'member@example.com','',1)`); err != nil {
		t.Fatal(err)
	}
	member := s.token(2)
	for _, token := range []string{admin, member} {
		for _, id := range []string{"alpha", "bravo"} {
			res := callAPI(t, s, "POST", "/api/v1/devices", token, map[string]string{"id": id, "name": id})
			if res.Code >= 300 {
				t.Fatal(res.Body.String())
			}
		}
	}
	var session struct{ Token string }
	json.Unmarshal(callAPI(t, s, "POST", "/api/v1/auth/device-token", admin, nil).Body.Bytes(), &session)
	for _, token := range []string{session.Token, member, ""} {
		if res := callAPI(t, s, "GET", "/api/v1/releases", token, nil); res.Code != 403 {
			t.Fatalf("unprivileged dashboard %d", res.Code)
		}
	}
	path := "/api/v1/devices/alpha/updates"
	if res := callAPI(t, s, "POST", path, session.Token, report{APK: 1}); res.Code != 200 {
		t.Fatal(res.Body.String())
	}
	if res := callAPI(t, s, "POST", "/api/v1/devices/bravo/updates", session.Token, report{APK: 1}); res.Code != 403 {
		t.Fatal("device session moved to a different device")
	}
	if res := callAPI(t, s, "POST", "/api/v1/auth/device-token", session.Token, nil); res.Code != 403 {
		t.Fatal("device session provisioned another session")
	}
	if res := callAPI(t, s, "GET", "/api/v1/releases", s.newSession(1, time.Now().Unix()+90, "v2."), nil); res.Code != 403 {
		t.Fatal("untyped session gained admin access")
	}

	initial := callAPI(t, s, "POST", path, member, map[string]any{"apk": 1, "jar": 4})
	var msg struct {
		Cursor string
		Offers map[string]offer
	}
	if err = json.Unmarshal(initial.Body.Bytes(), &msg); err != nil || msg.Cursor == "" {
		t.Fatal(initial.Body.String())
	}
	waiter := make(chan *httptest.ResponseRecorder, 1)
	cursor := msg.Cursor
	go func() {
		waiter <- callAPI(t, s, "POST", path, member, map[string]any{"cursor": cursor, "jar": 4, "apk": 1, "status": "waiting"})
	}()
	for i := 0; i < 100; i++ {
		var status string
		s.db.QueryRow(`SELECT status FROM update_reports WHERE owner=2 AND device='alpha'`).Scan(&status)
		if status == "waiting" {
			break
		}
		time.Sleep(5 * time.Millisecond)
	}
	p := rollout{Scope: "devices", Targets: []recipient{{2, "alpha"}}, Percent: 100, Force: true}
	payload := bytes.Repeat([]byte("release"), 320000)
	if res := uploadBundle(t, s, admin, key, "encrypted_8.jar", payload, p); res.Code != 201 {
		t.Fatal(res.Code, res.Body.String())
	}
	select {
	case res := <-waiter:
		if json.Unmarshal(res.Body.Bytes(), &msg) != nil || msg.Offers["jar"].Minimum != 8 || msg.Cursor == cursor {
			t.Fatal(res.Body.String())
		}
	case <-time.After(3 * time.Second):
		t.Fatal("watcher not notified")
	}
	for _, tc := range []struct {
		url, token string
		code       int
	}{{path + "/jar/8", member, 200}, {path + "/jar/8", admin, 404}, {"/api/v1/devices/bravo/updates/jar/8", member, 404}, {"/api/v1/plugins/latest", member, 404}, {"/api/v1/plugins/8", member, 404}} {
		res := callAPI(t, s, "GET", tc.url, tc.token, nil)
		if res.Code != tc.code || (res.Code == 200 && !bytes.Equal(res.Body.Bytes(), payload)) {
			t.Fatal(tc.url, res.Code)
		}
	}
	if res := uploadBundle(t, s, admin, key, "sun_2.apk", payload, fullRollout()); res.Code != 201 {
		t.Fatal(res.Body.String())
	}
	if res := callAPI(t, s, "GET", path+"/apk/2", member, nil); res.Code != 200 || !bytes.Equal(res.Body.Bytes(), payload) {
		t.Fatal("apk download")
	}
	var dashboard struct {
		Devices  []deviceReport
		Releases []release
	}
	response := callAPI(t, s, "GET", "/api/v1/releases", admin, nil)
	if json.Unmarshal(response.Body.Bytes(), &dashboard) != nil || len(dashboard.Releases) != 2 || len(dashboard.Devices) != 4 || !dashboard.Devices[0].Online || !dashboard.Devices[1].Online || dashboard.Devices[0].JAR+dashboard.Devices[1].JAR != 4 {
		t.Fatal(response.Body.String())
	}
	p.Paused = true
	if res := callAPI(t, s, "PUT", "/api/v1/releases/jar/8", admin, p); res.Code != 200 {
		t.Fatal(res.Body.String())
	}
	if res := callAPI(t, s, "GET", path+"/jar/8", member, nil); res.Code != 404 {
		t.Fatal("paused build remained available")
	}
	if res := callAPI(t, s, "PUT", "/api/v1/releases/jar/8", admin, fullRollout()); res.Code != 200 {
		t.Fatal(res.Body.String())
	}
	if res := callAPI(t, s, "GET", "/api/v1/plugins/latest", member, nil); res.Code != 200 {
		t.Fatal("full release unavailable to legacy clients")
	}
	if res := callAPI(t, s, "PUT", "/api/v1/releases/jar/8", admin, rollout{Scope: "devices", Percent: 100}); res.Code != 400 {
		t.Fatal("empty targets")
	}
}

func TestStableRolloutAndForcedFloor(t *testing.T) {
	p := rollout{Scope: "all", Percent: 10}
	wider := p
	wider.Percent = 50
	matched := 0
	for i := 0; i < 1000; i++ {
		target := recipient{1, fmt.Sprint(i)}
		if p.includes(target) {
			matched++
			if !wider.includes(target) {
				t.Fatal("widening lost a device")
			}
		}
	}
	if matched < 60 || matched > 150 {
		t.Fatalf("unexpected rollout size %d", matched)
	}
	force := fullRollout()
	force.Force = true
	items := []release{{artifact: artifact{Kind: "jar", Version: 5}, Policy: force}, {artifact: artifact{Kind: "jar", Version: 7}, Policy: fullRollout()}}
	choice := selectUpdates(items, recipient{2, "phone"})["jar"]
	if choice.Version != 7 || choice.Minimum != 5 {
		t.Fatal(choice)
	}
}

func TestLegacyReleaseMigration(t *testing.T) {
	s := testServer(t)
	token := initializeTestServer(t, s)
	if _, err := s.db.Exec(`INSERT INTO plugins VALUES(10,'encrypted_10.jar',x'616263',x'ff')`); err != nil {
		t.Fatal(err)
	}
	for i := 0; i < 2; i++ {
		if err := initReleases(s.db); err != nil {
			t.Fatal(err)
		}
	}
	if res := callAPI(t, s, "GET", "/api/v1/plugins/10", token, nil); res.Code != 200 || res.Body.String() != "abc" {
		t.Fatal(res.Body.String())
	}
}
