// ✅ Good：一个表对应一个 DO，字段映射显式且类型稳定

@Data
@Builder
@TenantIgnore // Good：默认继承 BaseDO 的实体不参与租户过滤，符合当前封装约定
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@TableName(value = "orders", autoResultMap = true)
@KeySequence("orders_seq") // Good：PostgreSQL 序列主键要显式声明
public class OrderDO extends BaseDO {

    @TableId
    private Long id;

    @TableField(typeHandler = UuidTypeHandler.class) // Good：UUID 业务唯一标识使用显式 typeHandler
    private UUID uuid;

    private Long userId;

    private BigDecimal amount;

    private String status;
}
