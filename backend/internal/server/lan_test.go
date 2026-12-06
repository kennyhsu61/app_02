package server

import (
	"encoding/base64"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestLANOnly(t *testing.T) {
	s := &Server{log: slog.New(slog.NewTextHandler(io.Discard, nil))}
	h := s.LANOnly(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(http.StatusNoContent) }))
	cases := map[string]int{
		"127.0.0.1:5000":     http.StatusNoContent,
		"192.168.0.23:5000":  http.StatusNoContent,
		"10.1.2.3:5000":      http.StatusNoContent,
		"[::1]:5000":         http.StatusNoContent,
		"8.8.8.8:5000":       http.StatusForbidden,
		"180.176.144.1:5000": http.StatusForbidden,
		"[2001:db8::1]:5000": http.StatusForbidden,
	}
	for addr, want := range cases {
		req := httptest.NewRequest("GET", "/api/v1/me", nil)
		req.RemoteAddr = addr
		req.Header.Set("X-Forwarded-For", "192.168.0.5") // 偽造的標頭不能繞過
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != want {
			t.Errorf("%s: got %d, want %d", addr, rec.Code, want)
		}
	}
}

func TestDecodeImageRejectsFake(t *testing.T) {
	// JPEG 檔頭 + 任意內容：不是可解析的圖片
	fake := []byte{0xFF, 0xD8, 0xFF, 0xE0, '<', 's', 'c', 'r', 'i', 'p', 't', '>'}
	if _, ok := decodeImage(base64.StdEncoding.EncodeToString(fake), 1024); ok {
		t.Fatal("fake JPEG accepted")
	}
}
