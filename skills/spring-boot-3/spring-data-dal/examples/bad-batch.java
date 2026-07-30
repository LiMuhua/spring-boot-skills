// ❌ Bad：批量写入被拆成逐行执行

@Service
@RequiredArgsConstructor
public class OrderBatchService {

    private final OrderDetailMapper orderDetailMapper;

    public void createOrderDetails(Long orderId, List<OrderDetailDO> details) {
        for (OrderDetailDO detail : details) { // Bad：循环逐条写库，性能差且事务开销大
            detail.setOrderId(orderId);
            orderDetailMapper.insert(detail);
        }
    }
}
