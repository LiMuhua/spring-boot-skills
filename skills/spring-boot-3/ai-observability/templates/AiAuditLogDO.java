package cn.iocoder.yudao.module.infra.dal.dataobject.logger;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;

/**
 * AI 审计日志表 ai_audit_log 实体映射 DO
 *
 * @author LiMuhua
 * @date 2026.07.28 13:14
 */
@Data
@Builder
@TenantIgnore
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@TableName("ai_audit_log")
@KeySequence("ai_audit_log_seq") // PgSQL 自增序列
@Schema(description = "AI审计日志表实体 DO")
public class AiAuditLogDO extends BaseDO {

    @TableId
    @Schema(description = "自增主键ID")
    private Long id;

    @Schema(description = "操作", requiredMode = Schema.RequiredMode.REQUIRED)
    private String operation;

    @Schema(description = "模型", requiredMode = Schema.RequiredMode.REQUIRED)
    private String model;

    @Schema(description = "输入 Token 数量", requiredMode = Schema.RequiredMode.REQUIRED)
    private int inputTokens;

    @Schema(description = "输出 Token 数量", requiredMode = Schema.RequiredMode.REQUIRED)
    private int outputTokens;

    @Schema(description = "预估花费；美元", requiredMode = Schema.RequiredMode.REQUIRED)
    private double estimatedCostUsd;

    @Schema(description = "花费时间；毫秒")
    private long latencyMs;

    @Schema(description = "成功标记", requiredMode = Schema.RequiredMode.REQUIRED)
    private boolean success;
    
}
