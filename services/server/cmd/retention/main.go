// Command retention 按用户配置清理超期原始生理样本。
//
// 用法：
//
//	go run ./cmd/retention -dry-run     # 只预览，不删除
//	go run ./cmd/retention              # 实际清理
//
// 也可挂到 Windows 计划任务或 Linux cron 每日执行一次。
package main

import (
	"context"
	"flag"
	"log"
	"os"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/retention"
)

func main() {
	dryRun := flag.Bool("dry-run", false, "只统计将被清理的条数，不执行删除")
	flag.Parse()

	dsn := os.Getenv("DATABASE_URL")
	if dsn == "" {
		log.Fatal("缺少环境变量 DATABASE_URL")
	}

	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()

	pool, err := pgxpool.New(ctx, dsn)
	if err != nil {
		log.Fatalf("连接数据库失败: %v", err)
	}
	defer pool.Close()

	now := time.Now().UTC()
	if *dryRun {
		rows, err := pool.Query(ctx, "SELECT user_id FROM user_preferences WHERE biometric_retention_days > 0")
		if err != nil {
			log.Fatalf("查询用户失败: %v", err)
		}
		var ids []string
		for rows.Next() {
			var id string
			if err = rows.Scan(&id); err == nil {
				ids = append(ids, id)
			}
		}
		rows.Close()
		log.Printf("[dry-run] 已启用保留策略的用户：%d 个", len(ids))
		return
	}

	svc := retention.NewService(pool)
	total, err := svc.Run(ctx, now)
	if err != nil {
		log.Fatalf("清理失败: %v", err)
	}
	log.Printf("清理完成，共删除 %d 条超期原始生理样本（日程、目标、专注记录不受影响）", total)
}
