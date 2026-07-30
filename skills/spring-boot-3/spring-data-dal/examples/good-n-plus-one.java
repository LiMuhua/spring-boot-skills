// ✅ Good：Service 只调用 Mapper 专用方法，Wrapper 留在 Mapper 内部

@Mapper
public interface OrderDetailMapper extends BaseMapperX<OrderDetailDO> {

    default List<OrderDetailDO> selectListByOrderIds(Collection<Long> orderIds) {
        return selectList(new LambdaQueryWrapperX<OrderDetailDO>() // Good：查询条件由 Mapper 封装
                .in(OrderDetailDO::getOrderId, orderIds));
    }
}

@Service
@RequiredArgsConstructor
public class OrderReadService {

    private final OrderMapper orderMapper;
    private final OrderDetailMapper orderDetailMapper;

    public List<OrderView> listByStatus(String status) {
        List<OrderDO> orders = orderMapper.selectListByStatus(status);
        if (orders.isEmpty()) { // Good：先拦住空结果，避免后续无意义批量查询
            return List.of();
        }
        List<Long> orderIds = orders.stream().map(OrderDO::getId).toList();
        Map<Long, List<OrderDetailDO>> detailsByOrderId = orderDetailMapper.selectListByOrderIds(orderIds)
                .stream()
                .collect(Collectors.groupingBy(OrderDetailDO::getOrderId));

        return orders.stream()
                .map(order -> OrderView.from(order, detailsByOrderId.getOrDefault(order.getId(), List.of())))
                .toList();
    }
}
