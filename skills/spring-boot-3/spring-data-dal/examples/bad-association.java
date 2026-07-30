// ❌ Bad：DO 保存关联对象，Service 还依赖 ORM 级联

public class OrderDO {

    private Long id;
    private List<OrderDetailDO> details; // Bad：集合关系不应直接映射到 DO
    private UserDO user;                 // Bad：实体引用会让边界和查询都变复杂
}
