package config

import (
	"errors"
	"fmt"
	"os"

	"gopkg.in/yaml.v3"
)

type Config struct {
	Server   ServerConfig   `yaml:"server"`
	MySQL    MySQLConfig    `yaml:"mysql"`
	Redis    RedisConfig    `yaml:"redis"`
	Security SecurityConfig `yaml:"security"`
	Social   SocialConfig   `yaml:"social"`
	AI       AIConfig       `yaml:"ai"`
}

type ServerConfig struct {
	Addr              string `yaml:"addr"`
	TrustProxyHeaders bool   `yaml:"trust_proxy_headers"`
	ReadTimeoutSec    int    `yaml:"read_timeout_sec"`
	WriteTimeoutSec   int    `yaml:"write_timeout_sec"`
	TLSCertFile       string `yaml:"tls_cert_file"`
	TLSKeyFile        string `yaml:"tls_key_file"`
	// TLSAddr 設定時：addr 維持 HTTP（區網測試用），另外在 TLSAddr 提供 HTTPS（對外用）
	TLSAddr string `yaml:"tls_addr"`
	// 共享物品照片存放目錄
	UploadDir string `yaml:"upload_dir"`
}

type MySQLConfig struct {
	Host               string `yaml:"host"`
	Port               int    `yaml:"port"`
	User               string `yaml:"user"`
	Password           string `yaml:"password"`
	Database           string `yaml:"database"`
	TLS                string `yaml:"tls"`         // "", "true", "skip-verify", "preferred"
	TLSCAFile          string `yaml:"tls_ca_file"` // 自簽憑證的 CA（MySQL 的 ca.pem）
	MaxOpenConns       int    `yaml:"max_open_conns"`
	MaxIdleConns       int    `yaml:"max_idle_conns"`
	ConnMaxLifetimeMin int    `yaml:"conn_max_lifetime_min"`
}

type RedisConfig struct {
	Addr      string `yaml:"addr"`
	Password  string `yaml:"password"`
	DB        int    `yaml:"db"`
	PoolSize  int    `yaml:"pool_size"`
	KeyPrefix string `yaml:"key_prefix"`
	TLS       bool   `yaml:"tls"`
}

type SecurityConfig struct {
	JWTSecret           string `yaml:"jwt_secret"`
	JWTIssuer           string `yaml:"jwt_issuer"`
	AccessTokenTTLMin   int    `yaml:"access_token_ttl_min"`
	RefreshTokenTTLDays int    `yaml:"refresh_token_ttl_days"`

	Argon2Time       uint32 `yaml:"argon2_time"`
	Argon2MemoryKB   uint32 `yaml:"argon2_memory_kb"`
	Argon2Threads    uint8  `yaml:"argon2_threads"`
	MaxConcurrentKDF int    `yaml:"max_concurrent_kdf"`

	PowTTLSec         int `yaml:"pow_ttl_sec"`
	PowBaseDifficulty int `yaml:"pow_base_difficulty"`
	PowHighDifficulty int `yaml:"pow_high_difficulty"`

	FailWindowMin           int `yaml:"fail_window_min"`
	FailEscalateThreshold   int `yaml:"fail_escalate_threshold"`
	IPFailEscalateThreshold int `yaml:"ip_fail_escalate_threshold"`
	AccountLockThreshold    int `yaml:"account_lock_threshold"`
	AccountLockMin          int `yaml:"account_lock_min"`

	ChallengePerIPPerMin int `yaml:"challenge_per_ip_per_min"`
	LoginPerIPPerMin     int `yaml:"login_per_ip_per_min"`
	RegisterPerIPPerHour int `yaml:"register_per_ip_per_hour"`
	RefreshPerIPPerMin   int `yaml:"refresh_per_ip_per_min"`

	MaxBiometricCredentials     int `yaml:"max_biometric_credentials"`
	BiometricChallengeTTLSec    int `yaml:"biometric_challenge_ttl_sec"`
	CredentialFailLockThreshold int `yaml:"credential_fail_lock_threshold"`
}

// SocialConfig 好友 / 群組 / 訊息 / 共享
type SocialConfig struct {
	InviteTTLMin       int `yaml:"invite_ttl_min"`        // 好友 QR Code 有效分鐘數
	MaxFriends         int `yaml:"max_friends"`           // 每人好友上限
	MaxGroupsOwned     int `yaml:"max_groups_owned"`      // 每人可建立群組上限
	MaxGroupMembers    int `yaml:"max_group_members"`     // 每群組人數上限
	MaxSharedItems     int `yaml:"max_shared_items"`      // 每人可共享物品上限
	MaxPhotoKB         int `yaml:"max_photo_kb"`          // 共享照片大小上限
	MessagesPerUserMin int `yaml:"messages_per_user_min"` // 每人每分鐘可發訊息數
}

// AIConfig AI 模擬穿搭（Google Gemini 圖片模型）。GeminiAPIKey 空白 = 功能關閉
type AIConfig struct {
	GeminiAPIKey    string `yaml:"gemini_api_key"`
	GeminiModel     string `yaml:"gemini_model"`
	GeminiEndpoint  string `yaml:"gemini_endpoint"`
	TryOnPerUserDay int    `yaml:"tryon_per_user_day"` // 每人每天可生成張數
	TryOnGlobalDay  int    `yaml:"tryon_global_day"`   // 全站每天上限（防止意外帳單）
	TryOnTimeoutSec int    `yaml:"tryon_timeout_sec"`
}

func defaults() *Config {
	c := &Config{}
	c.Server = ServerConfig{Addr: ":8081", ReadTimeoutSec: 15, WriteTimeoutSec: 20, UploadDir: "uploads"}
	c.MySQL = MySQLConfig{Host: "127.0.0.1", Port: 3306, Database: "life_admin", MaxOpenConns: 50, MaxIdleConns: 10, ConnMaxLifetimeMin: 30}
	c.Redis = RedisConfig{Addr: "127.0.0.1:6379", PoolSize: 50, KeyPrefix: "la:"}
	c.Security = SecurityConfig{
		JWTIssuer: "life-admin-api", AccessTokenTTLMin: 15, RefreshTokenTTLDays: 30,
		Argon2Time: 3, Argon2MemoryKB: 64 * 1024, Argon2Threads: 2, MaxConcurrentKDF: 8,
		PowTTLSec: 120, PowBaseDifficulty: 18, PowHighDifficulty: 22,
		FailWindowMin: 60, FailEscalateThreshold: 3, IPFailEscalateThreshold: 20,
		AccountLockThreshold: 10, AccountLockMin: 15,
		ChallengePerIPPerMin: 30, LoginPerIPPerMin: 20, RegisterPerIPPerHour: 5, RefreshPerIPPerMin: 30,
		MaxBiometricCredentials: 1, BiometricChallengeTTLSec: 120, CredentialFailLockThreshold: 5,
	}
	c.Social = SocialConfig{
		InviteTTLMin: 10, MaxFriends: 500, MaxGroupsOwned: 30, MaxGroupMembers: 50,
		MaxSharedItems: 2000, MaxPhotoKB: 1024, MessagesPerUserMin: 60,
	}
	c.AI = AIConfig{
		GeminiModel: "gemini-3.1-flash-image", GeminiEndpoint: "https://generativelanguage.googleapis.com/v1beta",
		TryOnPerUserDay: 3, TryOnGlobalDay: 20, TryOnTimeoutSec: 90,
	}
	return c
}

// Load reads the YAML config. Secrets can be overridden by env vars:
// MYSQL_PASSWORD, REDIS_PASSWORD, JWT_SECRET, GEMINI_API_KEY.
func Load(path string) (*Config, error) {
	c := defaults()
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, fmt.Errorf("read config: %w", err)
	}
	if err := yaml.Unmarshal(b, c); err != nil {
		return nil, fmt.Errorf("parse config: %w", err)
	}
	if v := os.Getenv("MYSQL_PASSWORD"); v != "" {
		c.MySQL.Password = v
	}
	if v := os.Getenv("REDIS_PASSWORD"); v != "" {
		c.Redis.Password = v
	}
	if v := os.Getenv("JWT_SECRET"); v != "" {
		c.Security.JWTSecret = v
	}
	if v := os.Getenv("GEMINI_API_KEY"); v != "" {
		c.AI.GeminiAPIKey = v
	}
	if len(c.Security.JWTSecret) < 32 || c.Security.JWTSecret == "CHANGE_ME" {
		return nil, errors.New("security.jwt_secret 必須設定為至少 32 字元的隨機字串")
	}
	if c.Security.PowBaseDifficulty < 8 || c.Security.PowHighDifficulty > 28 {
		return nil, errors.New("pow difficulty 必須介於 8~28")
	}
	if c.Security.MaxBiometricCredentials < 1 {
		c.Security.MaxBiometricCredentials = 1
	}
	return c, nil
}
