package server

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"log/slog"
	"math"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/golang-jwt/jwt/v5"
	"github.com/redis/go-redis/v9"

	"lifeadmin/internal/config"
	"lifeadmin/internal/security"
)

type Server struct {
	cfg       *config.Config
	db        *sql.DB
	rdb       *redis.Client
	tokens    *security.TokenMaker
	argon     security.Argon2Params
	dummyHash string
	kdfSem    chan struct{} // limits concurrent Argon2 (memory-hard) computations
	log       *slog.Logger
}

func New(cfg *config.Config, db *sql.DB, rdb *redis.Client, log *slog.Logger) (*Server, error) {
	s := &Server{cfg: cfg, db: db, rdb: rdb, log: log}
	sc := cfg.Security
	s.argon = security.Argon2Params{Time: sc.Argon2Time, Memory: sc.Argon2MemoryKB, Threads: sc.Argon2Threads, KeyLen: 32, SaltLen: 16}
	s.kdfSem = make(chan struct{}, max(1, sc.MaxConcurrentKDF))
	h, err := security.HashPassword("timing-equalizer-dummy-password", s.argon)
	if err != nil {
		return nil, err
	}
	s.dummyHash = h
	s.tokens = security.NewTokenMaker(sc.JWTSecret, sc.JWTIssuer, time.Duration(sc.AccessTokenTTLMin)*time.Minute)
	return s, nil
}

func (s *Server) Routes() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", s.handleHealth)

	// 公開 API（皆有頻率限制）
	mux.HandleFunc("POST /api/v1/auth/pow-challenge", s.handlePowChallenge)
	mux.HandleFunc("POST /api/v1/auth/register", s.handleRegister)
	mux.HandleFunc("POST /api/v1/auth/login", s.handleLogin)
	mux.HandleFunc("POST /api/v1/auth/biometric/challenge", s.handleBiometricLoginChallenge)
	mux.HandleFunc("POST /api/v1/auth/biometric/login", s.handleBiometricLogin)
	mux.HandleFunc("POST /api/v1/auth/refresh", s.handleRefresh)

	// 會員
	mux.Handle("POST /api/v1/auth/logout", s.auth(s.handleLogout))
	mux.Handle("GET /api/v1/me", s.auth(s.handleMe))
	mux.Handle("PATCH /api/v1/me", s.auth(s.handleUpdateMe))
	mux.Handle("POST /api/v1/me/password", s.auth(s.handleChangePassword))
	mux.Handle("PUT /api/v1/me/profile", s.auth(s.handleUpdateProfile))
	mux.Handle("PUT /api/v1/me/avatar", s.auth(s.handleSetAvatar))
	mux.Handle("DELETE /api/v1/me/avatar", s.auth(s.handleDeleteAvatar))
	mux.Handle("GET /api/v1/users/{id}/avatar", s.auth(s.handleUserAvatar))
	mux.Handle("DELETE /api/v1/me", s.auth(s.handleDeleteAccount))
	mux.Handle("POST /api/v1/me/vip-request", s.auth(s.handleVIPRequest))
	mux.Handle("POST /api/v1/me/terms", s.auth(s.handleAcceptTerms))
	mux.Handle("POST /api/v1/reports", s.auth(s.handleReport))
	mux.Handle("GET /api/v1/reports/mine", s.auth(s.handleMyReports))
	mux.Handle("POST /api/v1/me/stats", s.auth(s.handleReportStats))

	// 管理後台（需在 admin_users 內）
	adm := func(h http.HandlerFunc) http.Handler { return s.auth(s.adminOnly(h)) }
	mux.Handle("GET /api/v1/admin/me", adm(s.handleAdminMe))
	mux.Handle("GET /api/v1/admin/overview", adm(s.handleAdminOverview))
	mux.Handle("GET /api/v1/admin/users", adm(s.handleAdminUsers))
	mux.Handle("GET /api/v1/admin/users/{id}", adm(s.handleAdminUser))
	mux.Handle("POST /api/v1/admin/users/{id}/vip", adm(s.handleAdminSetVIP))
	mux.Handle("POST /api/v1/admin/users/{id}/block", adm(s.handleAdminBlock))
	mux.Handle("PUT /api/v1/admin/users/{id}/note", adm(s.handleAdminNote))
	mux.Handle("POST /api/v1/admin/users/{id}/password", adm(s.handleAdminSetPassword))
	mux.Handle("GET /api/v1/admin/vip-requests", adm(s.handleAdminVIPRequests))
	mux.Handle("POST /api/v1/admin/vip-requests/{id}", adm(s.handleAdminReviewVIP))
	mux.Handle("GET /api/v1/admin/groups", adm(s.handleAdminGroups))
	mux.Handle("GET /api/v1/admin/groups/{id}", adm(s.handleAdminGroup))
	mux.Handle("GET /api/v1/admin/stats", adm(s.handleAdminStats))
	mux.Handle("GET /api/v1/admin/reports", adm(s.handleAdminReports))
	mux.Handle("POST /api/v1/admin/reports/{id}", adm(s.handleAdminHandleReport))
	mux.Handle("GET /api/v1/admin/audit", adm(s.handleAdminAudit))

	// AI 模擬穿搭
	mux.Handle("GET /api/v1/outfit/tryon/quota", s.auth(s.handleTryOnQuota))
	mux.Handle("POST /api/v1/outfit/tryon", s.auth(s.handleTryOn))

	// 指紋
	mux.Handle("GET /api/v1/biometric/credentials", s.auth(s.handleListCredentials))
	mux.Handle("POST /api/v1/biometric/credentials/challenge", s.auth(s.handleCredentialChallenge))
	mux.Handle("POST /api/v1/biometric/credentials", s.auth(s.handleCreateCredential))
	mux.Handle("PATCH /api/v1/biometric/credentials/{id}", s.auth(s.handleRenameCredential))
	mux.Handle("DELETE /api/v1/biometric/credentials/{id}", s.auth(s.handleDeleteCredential))

	// 好友
	mux.Handle("GET /api/v1/friends", s.auth(s.handleListFriends))
	mux.Handle("DELETE /api/v1/friends/{id}", s.auth(s.handleDeleteFriend))
	mux.Handle("POST /api/v1/friends/invite", s.auth(s.handleCreateInvite))
	mux.Handle("POST /api/v1/friends/invite/accept", s.auth(s.handleAcceptInvite))
	mux.Handle("GET /api/v1/users/search", s.auth(s.handleSearchUser))
	mux.Handle("GET /api/v1/friend-requests", s.auth(s.handleListFriendRequests))
	mux.Handle("POST /api/v1/friend-requests", s.auth(s.handleSendFriendRequest))
	mux.Handle("POST /api/v1/friend-requests/{id}/{action}", s.auth(s.handleRespondFriendRequest))

	// 群組
	mux.Handle("GET /api/v1/groups", s.auth(s.handleListGroups))
	mux.Handle("POST /api/v1/groups", s.auth(s.handleCreateGroup))
	mux.Handle("GET /api/v1/groups/{id}", s.auth(s.handleGetGroup))
	mux.Handle("PATCH /api/v1/groups/{id}", s.auth(s.handleUpdateGroup))
	mux.Handle("DELETE /api/v1/groups/{id}", s.auth(s.handleDeleteGroup))
	mux.Handle("POST /api/v1/groups/{id}/members", s.auth(s.handleAddGroupMembers))
	mux.Handle("DELETE /api/v1/groups/{id}/members/{uid}", s.auth(s.handleRemoveGroupMember))

	// 共享物品
	mux.Handle("GET /api/v1/shares", s.auth(s.handleListShares))
	mux.Handle("GET /api/v1/shares/mine", s.auth(s.handleMyShares))
	mux.Handle("PUT /api/v1/shares/{uuid}", s.auth(s.handleUpsertShare))
	mux.Handle("DELETE /api/v1/shares/{uuid}", s.auth(s.handleDeleteShare))
	mux.Handle("GET /api/v1/shares/{id}/photo", s.auth(s.handleSharePhoto))
	mux.Handle("GET /api/v1/shares/{ref}/logs", s.auth(s.handleListShareLogs))
	mux.Handle("POST /api/v1/shares/{ref}/logs", s.auth(s.handleAddShareLog))
	mux.Handle("GET /api/v1/shares/pending", s.auth(s.handlePendingShareLogs))
	mux.Handle("POST /api/v1/shares/pending/ack", s.auth(s.handleAckShareLogs))

	// 群組共用行事曆
	mux.Handle("GET /api/v1/group-events", s.auth(s.handleListGroupEvents))
	mux.Handle("POST /api/v1/group-events", s.auth(s.handleCreateGroupEvent))
	mux.Handle("PATCH /api/v1/group-events/{id}", s.auth(s.handleUpdateGroupEvent))
	mux.Handle("DELETE /api/v1/group-events/{id}", s.auth(s.handleDeleteGroupEvent))

	// 訊息
	mux.Handle("GET /api/v1/conversations", s.auth(s.handleListConversations))
	mux.Handle("GET /api/v1/messages", s.auth(s.handleListMessages))
	mux.Handle("POST /api/v1/messages", s.auth(s.handleSendMessage))
	mux.Handle("POST /api/v1/conversations/read", s.auth(s.handleMarkRead))
	mux.Handle("GET /api/v1/unread", s.auth(s.handleUnread))

	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		s.fail(w, apiError{http.StatusNotFound, CodeNotFound, "API 不存在", 0})
	})
	return s.recoverer(s.logRequests(s.securityHeaders(mux)))
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 2*time.Second)
	defer cancel()
	if err := s.db.PingContext(ctx); err != nil {
		s.fail(w, errUnavailable)
		return
	}
	if err := s.rdb.Ping(ctx).Err(); err != nil {
		s.fail(w, errUnavailable)
		return
	}
	s.ok(w, map[string]string{"status": "ok"})
}

// ---------- middleware ----------

type ctxAuthKey struct{}

type authInfo struct {
	UserID    int64
	SessionID string
}

func authFrom(ctx context.Context) authInfo {
	v, _ := ctx.Value(ctxAuthKey{}).(authInfo)
	return v
}

func (s *Server) auth(h http.HandlerFunc) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hdr := r.Header.Get("Authorization")
		if !strings.HasPrefix(hdr, "Bearer ") {
			s.fail(w, errUnauthorized)
			return
		}
		claims, err := s.tokens.Parse(strings.TrimPrefix(hdr, "Bearer "))
		if err != nil {
			if errors.Is(err, jwt.ErrTokenExpired) {
				s.fail(w, errTokenExpired)
				return
			}
			s.fail(w, errUnauthorized)
			return
		}
		uid, err := strconv.ParseInt(claims.Subject, 10, 64)
		if err != nil || claims.SessionID == "" {
			s.fail(w, errUnauthorized)
			return
		}
		// Session 必須仍存在於 Redis（登出 / 撤銷後立即失效）
		v, err := s.rdb.Get(r.Context(), s.key("sess", claims.SessionID)).Result()
		if errors.Is(err, redis.Nil) || (err == nil && v != claims.Subject) {
			s.fail(w, errSessionRevoked)
			return
		}
		if err != nil {
			s.log.Error("redis session check", "err", err)
			s.fail(w, errUnavailable)
			return
		}
		// 每個帳號的總請求量上限（防止被盜用的 Token 或異常程式大量抓取 / 灌資料）
		if e := s.rateLimit(r.Context(), "rl:api:user:"+itoa(uid), 600, time.Minute); e != nil {
			s.fail(w, *e)
			return
		}
		s.markActive(r.Context(), uid)
		ctx := context.WithValue(r.Context(), ctxAuthKey{}, authInfo{UserID: uid, SessionID: claims.SessionID})
		h(w, r.WithContext(ctx))
	})
}

func (s *Server) securityHeaders(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("X-Frame-Options", "DENY")
		h.Set("Cache-Control", "no-store")
		h.Set("Referrer-Policy", "no-referrer")
		if r.TLS != nil {
			h.Set("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
		}
		next.ServeHTTP(w, r)
	})
}

// LANOnly 只允許本機 / 區網（私有 IP）來源，用於明文 HTTP 埠。
// 以 TCP 連線來源判斷，不採信 X-Forwarded-For（可被偽造）。
func (s *Server) LANOnly(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		host, _, err := net.SplitHostPort(r.RemoteAddr)
		ip := net.ParseIP(host)
		if err != nil || ip == nil || !(ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast()) {
			s.log.Warn("blocked non-LAN plain HTTP", "ip", host, "path", r.URL.Path)
			s.fail(w, apiError{http.StatusForbidden, CodeForbidden, "請使用 HTTPS 連線", 0})
			return
		}
		next.ServeHTTP(w, r)
	})
}

type statusRecorder struct {
	http.ResponseWriter
	status int
}

func (r *statusRecorder) WriteHeader(code int) {
	r.status = code
	r.ResponseWriter.WriteHeader(code)
}

func (s *Server) logRequests(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		rec := &statusRecorder{ResponseWriter: w, status: 200}
		next.ServeHTTP(rec, r)
		s.log.Info("http", "method", r.Method, "path", r.URL.Path, "status", rec.status,
			"ms", time.Since(start).Milliseconds(), "ip", s.clientIP(r))
	})
}

func (s *Server) recoverer(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		defer func() {
			if v := recover(); v != nil {
				s.log.Error("panic", "err", v, "path", r.URL.Path)
				s.fail(w, errInternal)
			}
		}()
		next.ServeHTTP(w, r)
	})
}

// ---------- helpers ----------

func (s *Server) clientIP(r *http.Request) string {
	if s.cfg.Server.TrustProxyHeaders {
		if xff := r.Header.Get("X-Forwarded-For"); xff != "" {
			first, _, _ := strings.Cut(xff, ",")
			if ip := net.ParseIP(strings.TrimSpace(first)); ip != nil {
				return ip.String()
			}
		}
		if ip := net.ParseIP(strings.TrimSpace(r.Header.Get("X-Real-IP"))); ip != nil {
			return ip.String()
		}
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func (s *Server) key(parts ...string) string {
	return s.cfg.Redis.KeyPrefix + strings.Join(parts, ":")
}

// INCR + 首次設定過期（固定視窗計數器）
var incrScript = redis.NewScript(`
local c = redis.call('INCR', KEYS[1])
if redis.call('PTTL', KEYS[1]) < 0 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
return c`)

// 一次性取出（相容 Redis < 6.2 無 GETDEL）
var getDelScript = redis.NewScript(`
local v = redis.call('GET', KEYS[1])
if v then redis.call('DEL', KEYS[1]) end
return v`)

func (s *Server) incr(ctx context.Context, key string, window time.Duration) (int64, error) {
	return incrScript.Run(ctx, s.rdb, []string{s.key(key)}, window.Milliseconds()).Int64()
}

func (s *Server) getDel(ctx context.Context, key string) (string, error) {
	return getDelScript.Run(ctx, s.rdb, []string{s.key(key)}).Text()
}

// rateLimit 超過上限回傳 429；Redis 故障時 fail-closed。
func (s *Server) rateLimit(ctx context.Context, key string, limit int, window time.Duration) *apiError {
	n, err := s.incr(ctx, key, window)
	if err != nil {
		s.log.Error("rate limit", "err", err)
		e := errUnavailable
		return &e
	}
	if n > int64(limit) {
		return &apiError{http.StatusTooManyRequests, CodeRateLimited, "請求過於頻繁，請稍後再試", s.ttlSec(ctx, key)}
	}
	return nil
}

func (s *Server) ttlSec(ctx context.Context, key string) int {
	d, err := s.rdb.PTTL(ctx, s.key(key)).Result()
	if err != nil || d <= 0 {
		return 0
	}
	return int(math.Ceil(d.Seconds()))
}

func (s *Server) hashPassword(ctx context.Context, pw string) (string, error) {
	select {
	case s.kdfSem <- struct{}{}:
	case <-ctx.Done():
		return "", ctx.Err()
	}
	defer func() { <-s.kdfSem }()
	return security.HashPassword(pw, s.argon)
}

func (s *Server) verifyPassword(ctx context.Context, pw, hash string) (bool, error) {
	select {
	case s.kdfSem <- struct{}{}:
	case <-ctx.Done():
		return false, ctx.Err()
	}
	defer func() { <-s.kdfSem }()
	return security.VerifyPassword(pw, hash)
}

func decodeJSON(w http.ResponseWriter, r *http.Request, dst any) error {
	return decodeJSONLimit(w, r, dst, 16<<10)
}

func decodeJSONLimit(w http.ResponseWriter, r *http.Request, dst any, limit int64) error {
	r.Body = http.MaxBytesReader(w, r.Body, limit)
	dec := json.NewDecoder(r.Body)
	dec.DisallowUnknownFields()
	return dec.Decode(dst)
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n]
}
