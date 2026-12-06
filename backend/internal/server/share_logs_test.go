package server

import (
	"encoding/json"
	"testing"
)

func payloadOf(t *testing.T, s string) map[string]any {
	t.Helper()
	m := map[string]any{}
	if err := json.Unmarshal([]byte(s), &m); err != nil {
		t.Fatal(err)
	}
	return m
}

func TestApplyConsumableWithBatches(t *testing.T) {
	p := payloadOf(t, `{"use_type_code":"CONSUMABLE","quantity":3,"unit":"瓶","expiry_date":"2027-01-10",
		"batches":[{"left":2,"expiry_date":"2027-03-01"},{"left":1,"expiry_date":"2027-01-10"}]}`)
	// 用 2 瓶：先用 1/10 到期的 1 瓶，再用 3/1 的 1 瓶
	applyShareLog(p, pendingLog{"use", 2, ""})
	if p["quantity"].(float64) != 1 || p["stock"] != "剩 1 瓶" {
		t.Fatalf("quantity/stock = %v / %v", p["quantity"], p["stock"])
	}
	if p["expiry_date"] != "2027-03-01" {
		t.Fatalf("expiry = %v, want earliest remaining batch 2027-03-01", p["expiry_date"])
	}
	// 補 4 瓶，較早到期 → 有效期限改成新批次
	applyShareLog(p, pendingLog{"restock", 4, "2027-02-01"})
	if p["quantity"].(float64) != 5 || p["expiry_date"] != "2027-02-01" || p["status"] != "使用中" {
		t.Fatalf("after restock: %v", p)
	}
	// 全部用完
	applyShareLog(p, pendingLog{"use", 9, ""})
	if p["quantity"].(float64) != 0 || p["status"] != "已用完" {
		t.Fatalf("after use all: %v", p)
	}
}

func TestApplyPortion(t *testing.T) {
	// 奶粉 2 罐、每罐 40 匙、剩 50 匙（舊版快照只有中文 use_type）
	p := payloadOf(t, `{"use_type":"可使用 N 次","quantity":2,"remaining":50,"portions":40,"unit":"罐"}`)
	applyShareLog(p, pendingLog{"use", 15, ""})
	if p["remaining"].(float64) != 35 || p["quantity"].(float64) != 1 {
		t.Fatalf("after use: %v", p)
	}
	if p["stock"] != "剩 35 次（約 1 罐）" {
		t.Fatalf("stock = %v", p["stock"])
	}
	applyShareLog(p, pendingLog{"restock", 1, "2028-01-01"})
	if p["remaining"].(float64) != 75 || p["quantity"].(float64) != 2 || p["expiry_date"] != "2028-01-01" {
		t.Fatalf("after restock: %v", p)
	}
}

func TestApplyReusable(t *testing.T) {
	p := payloadOf(t, `{"use_type_code":"REUSABLE","quantity":1,"use_count":4,"unit":"件"}`)
	applyShareLog(p, pendingLog{"use", 1, ""})
	if p["use_count"].(float64) != 5 || p["quantity"].(float64) != 1 || p["stock"] != "已使用 5 次" {
		t.Fatalf("reusable: %v", p)
	}
}
