// 執行 SQL 檔：go run ./cmd/migrate -config config.yaml [-create-db] sql/schema.sql
//   -create-db：資料庫不存在時先建立（utf8mb4）
package main

import (
	"context"
	"flag"
	"fmt"
	"os"
	"strings"
	"time"

	"lifeadmin/internal/config"
	"lifeadmin/internal/storage"
)

func main() {
	cfgPath := flag.String("config", "config.yaml", "config file")
	createDB := flag.Bool("create-db", false, "資料庫不存在時先建立")
	flag.Parse()
	cfg, err := config.Load(*cfgPath)
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	if *createDB {
		mc := cfg.MySQL
		name := mc.Database
		mc.Database = ""
		root, err := storage.OpenMySQL(mc)
		if err != nil {
			fmt.Fprintln(os.Stderr, err)
			os.Exit(1)
		}
		if _, err := root.Exec("CREATE DATABASE IF NOT EXISTS `" + name + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"); err != nil {
			fmt.Fprintln(os.Stderr, "create database:", err)
			os.Exit(1)
		}
		_ = root.Close()
		fmt.Println("OK database", name)
	}
	db, err := storage.OpenMySQL(cfg.MySQL)
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	defer db.Close()
	ctx, cancel := context.WithTimeout(context.Background(), time.Minute)
	defer cancel()
	for _, f := range flag.Args() {
		b, err := os.ReadFile(f)
		if err != nil {
			fmt.Fprintln(os.Stderr, err)
			os.Exit(1)
		}
		for _, stmt := range splitSQL(string(b)) {
			if _, err := db.ExecContext(ctx, stmt); err != nil {
				fmt.Fprintf(os.Stderr, "%s: %v\n--- %s\n", f, err, stmt)
				os.Exit(1)
			}
		}
		fmt.Println("OK", f)
	}
}

// 去除 -- 註解後以分號切割（不支援字串內含分號的語句）
func splitSQL(s string) []string {
	var lines []string
	for _, l := range strings.Split(s, "\n") {
		if t := strings.TrimSpace(l); t != "" && !strings.HasPrefix(t, "--") {
			lines = append(lines, l)
		}
	}
	var out []string
	for _, p := range strings.Split(strings.Join(lines, "\n"), ";") {
		if p = strings.TrimSpace(p); p != "" {
			out = append(out, p)
		}
	}
	return out
}
