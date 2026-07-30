// ❌ Bad：DO 混入了关联对象、集合字段和不稳定类型

public class OrderDO {

    private Long id;
    private String uuid;
    private double amount;
    private String status;

    private OrderDO parentOrder;           // Bad：DO 里直接放实体引用，会引入隐式关联和 N+1 风险
    private List<OrderDetailDO> details;    // Bad：集合字段不是单表映射，会让持久化边界失真
}
