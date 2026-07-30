/*
 Navicat Premium Dump SQL

 Source Server         : 本地PgSQL
 Source Server Type    : PostgreSQL
 Source Server Version : 180000 (180000)
 Source Host           : localhost:5432
 Source Catalog        : mlk-admin
 Source Schema         : public

 Target Server Type    : PostgreSQL
 Target Server Version : 180000 (180000)
 File Encoding         : 65001

 Date: 28/07/2026 14:21:23
*/


-- ----------------------------
-- Table structure for ai_audit_log
-- ----------------------------
DROP TABLE IF EXISTS "public"."ai_audit_log";
CREATE TABLE "public"."ai_audit_log" (
  "id" int8 NOT NULL DEFAULT nextval('asset.asset_biz_files_seq'::regclass),
  "operation" varchar(255) COLLATE "pg_catalog"."default" NOT NULL,
  "model" varchar(64) COLLATE "pg_catalog"."default" NOT NULL,
  "inputTokens" int4 NOT NULL,
  "outputTokens" int4 NOT NULL,
  "estimatedCostUsd" numeric(10,2) NOT NULL,
  "latencyMs" int8,
  "success" bool NOT NULL,
  "creator" varchar(64) COLLATE "pg_catalog"."default",
  "create_time" timestamp(6),
  "updater" varchar(64) COLLATE "pg_catalog"."default",
  "update_time" timestamp(6),
  "deleted" int2 NOT NULL DEFAULT 0
)
;
COMMENT ON COLUMN "public"."ai_audit_log"."id" IS 'ID，自增主键';
COMMENT ON COLUMN "public"."ai_audit_log"."operation" IS '操作';
COMMENT ON COLUMN "public"."ai_audit_log"."model" IS '模型';
COMMENT ON COLUMN "public"."ai_audit_log"."inputTokens" IS '输入Token数量';
COMMENT ON COLUMN "public"."ai_audit_log"."outputTokens" IS '输出Token数量';
COMMENT ON COLUMN "public"."ai_audit_log"."estimatedCostUsd" IS '预估花费；美元';
COMMENT ON COLUMN "public"."ai_audit_log"."latencyMs" IS '花费时间；毫秒';
COMMENT ON COLUMN "public"."ai_audit_log"."success" IS '成功标记';
COMMENT ON COLUMN "public"."ai_audit_log"."creator" IS '创建者';
COMMENT ON COLUMN "public"."ai_audit_log"."create_time" IS '创建时间';
COMMENT ON COLUMN "public"."ai_audit_log"."updater" IS '更新者';
COMMENT ON COLUMN "public"."ai_audit_log"."update_time" IS '更新时间';
COMMENT ON COLUMN "public"."ai_audit_log"."deleted" IS '是否删除：0 未删除；1 已删除';
COMMENT ON TABLE "public"."ai_audit_log" IS 'AI 审计日志';

-- ----------------------------
-- Records of ai_audit_log
-- ----------------------------

-- ----------------------------
-- Primary Key structure for table ai_audit_log
-- ----------------------------
ALTER TABLE "public"."ai_audit_log" ADD CONSTRAINT "ai_audit_log_pkey" PRIMARY KEY ("id");
