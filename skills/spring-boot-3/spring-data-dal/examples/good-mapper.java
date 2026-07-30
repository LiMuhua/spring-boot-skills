// ✅ Good：SQL 条件只放在 Mapper 方法里

@Mapper
public interface OrderMapper extends BaseMapperX<OrderDO> {

    default List<OrderDO> selectListByStatus(String status) {
        return selectList(new LambdaQueryWrapperX<OrderDO>() // Good：Wrapper 封装在 Mapper 内部
                .eq(OrderDO::getStatus, status)
                .orderByDesc(OrderDO::getCreateTime)
                .orderByDesc(OrderDO::getId));
    }

    default boolean selectExistsByUuidAndStatus(UUID uuid, String status) {
        return selectCount(new LambdaQueryWrapperX<OrderDO>() // Good：存在性判断不加载完整记录
                .eq(OrderDO::getUuid, uuid)
                .eq(OrderDO::getStatus, status)) > 0;
    }

    List<OrderSummaryRespDTO> selectSummaryList(@Param("status") String status);
}

@Service
@RequiredArgsConstructor
public class OrderQueryService {

    private final OrderMapper orderMapper;

    public List<OrderDO> listByStatus(String status) {
        return orderMapper.selectListByStatus(status); // Good：Service 只调用 Mapper 专用方法
    }
}
