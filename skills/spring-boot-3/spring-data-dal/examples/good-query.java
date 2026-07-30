// ✅ Good：Mapper 提供专用查询方法和 DTO 投影

@Mapper
public interface OrderQueryMapper extends BaseMapperX<OrderDO> {

    default boolean selectExistsByUuidAndStatus(UUID uuid, String status) {
        return selectCount(new LambdaQueryWrapperX<OrderDO>() // Good：仅做存在性判断，不查全量数据
                .eq(OrderDO::getUuid, uuid)
                .eq(OrderDO::getStatus, status)) > 0;
    }

    List<OrderSummaryViewDTO> selectSummaryList(@Param("status") String status);
}

/*
 Good：复杂查询下沉到 Mapper 的 XML 中，SQL 可控且返回 DTO
<select id="selectSummaryList" resultType="com.example.module.order.dal.view.OrderSummaryViewDTO">
    SELECT o.id, o.uuid, o.status, o.amount, COUNT(od.id) AS detailCount
    FROM orders o
    LEFT JOIN order_details od ON od.order_id = o.id
    WHERE o.status = #{status}
    GROUP BY o.id, o.uuid, o.status, o.amount
</select>
*/
