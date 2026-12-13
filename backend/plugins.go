package main

import (
	"archive/zip"
	"bytes"
	"crypto"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"database/sql"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"regexp"
	"strconv"
	"time"
)

const chunkSize = 1 << 20

var packagePattern = regexp.MustCompile(`^(?:encrypted_([1-9][0-9]{0,14})\.jar|sun_([1-9][0-9]{0,9})\.apk)$`)

type artifact struct {
	Kind      string `json:"kind"`
	Version   int64  `json:"version"`
	FileName  string `json:"fileName"`
	Signature []byte `json:"signature"`
	SHA256    string `json:"sha256"`
	Size      int64  `json:"size"`
}

type release struct {
	artifact
	Policy    rollout `json:"policy"`
	CreatedAt int64   `json:"createdAt"`
}

// Keep metadata reads independent of artifact size. Chunks bound memory for concurrent APK downloads.
func initReleases(db *sql.DB) error {
	tx, err := db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err = tx.Exec(`CREATE TABLE IF NOT EXISTS releases(
 kind TEXT NOT NULL,version INTEGER NOT NULL,name TEXT NOT NULL,signature BLOB NOT NULL,
 sha256 TEXT NOT NULL,size INTEGER NOT NULL,policy TEXT NOT NULL,created INTEGER NOT NULL,
 PRIMARY KEY(kind,version));
 CREATE TABLE IF NOT EXISTS release_chunks(kind TEXT NOT NULL,version INTEGER NOT NULL,part INTEGER NOT NULL,data BLOB NOT NULL,PRIMARY KEY(kind,version,part));
 CREATE TABLE IF NOT EXISTS update_reports(owner INTEGER NOT NULL,device TEXT NOT NULL,jar INTEGER NOT NULL,apk INTEGER NOT NULL,status TEXT NOT NULL,seen INTEGER NOT NULL,PRIMARY KEY(owner,device));`); err != nil {
		return err
	}
	// Move pre-upgrade releases transactionally, preserving the original signatures and legacy URLs.
	for {
		a := artifact{Kind: "jar"}
		var data []byte
		err = tx.QueryRow(`SELECT version,name,payload,signature FROM plugins ORDER BY version LIMIT 1`).Scan(&a.Version, &a.FileName, &data, &a.Signature)
		if err == sql.ErrNoRows {
			break
		}
		if err != nil {
			return err
		}
		a.Size = int64(len(data))
		hash := sha256.Sum256(data)
		a.SHA256 = hex.EncodeToString(hash[:])
		if err = insertRelease(tx, a, fullRollout(), bytes.NewReader(data)); err != nil {
			return err
		}
		if _, err = tx.Exec(`DELETE FROM plugins WHERE version=?`, a.Version); err != nil {
			return err
		}
	}
	return tx.Commit()
}

func insertRelease(tx *sql.Tx, a artifact, p rollout, source io.Reader) error {
	policy, _ := json.Marshal(p)
	_, err := tx.Exec(`INSERT INTO releases VALUES(?,?,?,?,?,?,?,?)`, a.Kind, a.Version, a.FileName, a.Signature, a.SHA256, a.Size, string(policy), time.Now().Unix())
	if err != nil {
		return err
	}
	buf := make([]byte, chunkSize)
	for offset := int64(0); offset < a.Size; offset += chunkSize {
		n, err := io.ReadFull(source, buf[:min(int64(chunkSize), a.Size-offset)])
		if err != nil {
			return err
		}
		if _, err = tx.Exec(`INSERT INTO release_chunks VALUES(?,?,?,?)`, a.Kind, a.Version, offset/chunkSize, buf[:n]); err != nil {
			return err
		}
	}
	return nil
}

func releaseError(w http.ResponseWriter, code int, message string) {
	jsonOut(w, code, map[string]string{"error": message})
}

func updateKey() (*rsa.PublicKey, error) {
	publicBytes, err := base64.StdEncoding.DecodeString(os.Getenv("PLUGIN_PUBLIC_KEY"))
	if err != nil {
		return nil, err
	}
	key, err := x509.ParsePKIXPublicKey(publicBytes)
	if err != nil {
		return nil, err
	}
	k, ok := key.(*rsa.PublicKey)
	if !ok || k.N.BitLen() < 2048 {
		return nil, fmt.Errorf("invalid RSA key")
	}
	return k, nil
}

// Both upload paths authenticate the exact name (kind + version), NUL and original file bytes.
func (s *server) publish(w http.ResponseWriter, name string, signature []byte, size int64, source io.ReadSeeker, p rollout) {
	m := packagePattern.FindStringSubmatch(name)
	if m == nil || size < 13 || size > 256<<20 || (m[1] != "" && size > 64<<20) {
		releaseError(w, 400, "更新包名称或大小无效")
		return
	}
	a := artifact{FileName: name, Size: size, Kind: "jar", Signature: signature}
	if m[2] != "" {
		a.Kind = "apk"
	}
	a.Version, _ = strconv.ParseInt(m[1]+m[2], 10, 64)
	if a.Kind == "apk" && a.Version > 2100000000 {
		releaseError(w, 400, "APK 版本号无效")
		return
	}
	if !s.validRollout(p) {
		releaseError(w, 400, "发布范围、设备或比例无效")
		return
	}
	key, err := updateKey()
	if err != nil {
		releaseError(w, 503, "请配置有效的 PLUGIN_PUBLIC_KEY（RSA 2048 位或以上）")
		return
	}
	signed, hash := sha256.New(), sha256.New()
	signed.Write([]byte(name + "\x00"))
	n, err := io.Copy(io.MultiWriter(signed, hash), source)
	if err != nil || n != size || rsa.VerifyPKCS1v15(key, crypto.SHA256, signed.Sum(nil), signature) != nil {
		releaseError(w, 400, "更新包签名无效")
		return
	}
	a.SHA256 = hex.EncodeToString(hash.Sum(nil))
	if _, err = source.Seek(0, io.SeekStart); err != nil {
		releaseError(w, 400, "无法读取更新包")
		return
	}
	tx, err := s.db.Begin()
	if err != nil {
		releaseError(w, 500, "数据库错误")
		return
	}
	defer tx.Rollback()
	var latest int64
	if err = tx.QueryRow(`SELECT COALESCE(MAX(version),0) FROM releases WHERE kind=?`, a.Kind).Scan(&latest); err != nil {
		releaseError(w, 500, "数据库错误")
		return
	}
	if a.Version <= latest {
		releaseError(w, 409, "版本号必须高于已发布版本")
		return
	}
	if err = insertRelease(tx, a, p, source); err != nil || tx.Commit() != nil {
		releaseError(w, 500, "保存更新包失败")
		return
	}
	s.updates.notify()
	jsonOut(w, 201, a)
}

// Legacy Gradle publishers always publish a full, optional JAR.
func (s *server) uploadPlugin(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	var input struct {
		FileName           string
		Payload, Signature []byte
	}
	if json.NewDecoder(r.Body).Decode(&input) != nil || len(input.FileName) < 5 || !bytes.HasSuffix([]byte(input.FileName), []byte(".jar")) {
		releaseError(w, 400, "invalid plugin")
		return
	}
	s.publish(w, input.FileName, input.Signature, int64(len(input.Payload)), bytes.NewReader(input.Payload), fullRollout())
}

// The offline packer uses STORE so the signed entry can be streamed twice without unzipping to disk.
func (s *server) uploadRelease(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	if err := r.ParseMultipartForm(2 << 20); err != nil {
		releaseError(w, 400, "更新包过大或表单无效")
		return
	}
	defer r.MultipartForm.RemoveAll()
	var p rollout
	if json.Unmarshal([]byte(r.PostFormValue("policy")), &p) != nil {
		releaseError(w, 400, "缺少发布策略")
		return
	}
	f, header, err := r.FormFile("bundle")
	if err != nil {
		releaseError(w, 400, "请选择更新 ZIP")
		return
	}
	defer f.Close()
	z, err := zip.NewReader(f, header.Size)
	if err != nil || len(z.File) != 2 {
		releaseError(w, 400, "请选择打包脚本生成的 ZIP")
		return
	}
	data, sig := z.File[0], z.File[1]
	if !packagePattern.MatchString(data.Name) {
		data, sig = sig, data
	}
	if sig.Name != data.Name+".sig" || sig.UncompressedSize64 > 2048 || data.Method != zip.Store || data.UncompressedSize64 != data.CompressedSize64 || data.UncompressedSize64 > 256<<20 {
		releaseError(w, 400, "更新包格式错误")
		return
	}
	reader, err := sig.Open()
	if err != nil {
		releaseError(w, 400, "无法读取签名")
		return
	}
	defer reader.Close()
	signature, err := io.ReadAll(io.LimitReader(reader, 2049))
	if err != nil {
		releaseError(w, 400, "签名损坏")
		return
	}
	offset, err := data.DataOffset()
	if err != nil {
		releaseError(w, 400, "更新文件损坏")
		return
	}
	size := int64(data.UncompressedSize64)
	s.publish(w, data.Name, signature, size, io.NewSectionReader(f, offset, size), p)
}

func (s *server) releases() ([]release, error) {
	rows, err := s.db.Query(`SELECT kind,version,name,signature,sha256,size,policy,created FROM releases ORDER BY created DESC,version DESC`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	list := []release{}
	for rows.Next() {
		var item release
		var policy string
		if err = rows.Scan(&item.Kind, &item.Version, &item.FileName, &item.Signature, &item.SHA256, &item.Size, &policy, &item.CreatedAt); err != nil {
			return nil, err
		}
		if err = json.Unmarshal([]byte(policy), &item.Policy); err != nil {
			return nil, err
		}
		list = append(list, item)
	}
	return list, rows.Err()
}

func (s *server) streamArtifact(w http.ResponseWriter, r *http.Request, a artifact) {
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Content-Length", strconv.FormatInt(a.Size, 10))
	for offset := int64(0); offset < a.Size; offset += chunkSize {
		var data []byte
		if s.db.QueryRowContext(r.Context(), `SELECT data FROM release_chunks WHERE kind=? AND version=? AND part=?`, a.Kind, a.Version, offset/chunkSize).Scan(&data) != nil {
			return
		}
		if _, err := w.Write(data); err != nil {
			return
		}
	}
}

// An old client cannot identify a device, so neither old route may expose staged builds.
func (s *server) legacyPlugin(w http.ResponseWriter, r *http.Request, download bool) {
	if _, ok := s.auth(r); !ok {
		releaseError(w, 401, "unauthorized")
		return
	}
	items, err := s.releases()
	if err != nil {
		releaseError(w, 500, "database error")
		return
	}
	var best artifact
	for _, item := range items {
		if item.Kind != "jar" || item.Policy.Scope != "all" || item.Policy.Percent != 100 || item.Policy.Paused {
			continue
		}
		if download && strconv.FormatInt(item.Version, 10) != r.PathValue("version") {
			continue
		}
		if item.Version > best.Version {
			best = item.artifact
		}
	}
	if best.Version == 0 {
		releaseError(w, 404, "no plugin published")
		return
	}
	if download {
		s.streamArtifact(w, r, best)
	} else {
		jsonOut(w, 200, best)
	}
}
func (s *server) latestPlugin(w http.ResponseWriter, r *http.Request)   { s.legacyPlugin(w, r, false) }
func (s *server) downloadPlugin(w http.ResponseWriter, r *http.Request) { s.legacyPlugin(w, r, true) }
