// ❌ Bad：Service 循环查询并反复构造 Wrapper，容易产生 N+1

@Service
@RequiredArgsConstructor
public class OrderReadService {

    private final OrderMapper orderMapper;
    private final OrderDetailMapper orderDetailMapper;

    public List<OrderView> listByStatus(String status) {
        List<OrderDO> orders = orderMapper.selectList(new LambdaQueryWrapperX<OrderDO>() // Bad：Service 直接拼查询条件
                .eq(OrderDO::getStatus, status));

        return orders.stream()
                .map(order -> {
                    List<OrderDetailDO> details = orderDetailMapper.selectList(new LambdaQueryWrapperX<OrderDetailDO>() // Bad：循环内再查子表
                            .eq(OrderDetailDO::getOrderId, order.getId()));
                    return OrderView.from(order, details);
                })
                .toList();
    }
}
