// ✅ Good：批量写入走 Mapper 批量能力

@Service
@RequiredArgsConstructor
public class OrderBatchService {

    private final OrderDetailMapper orderDetailMapper;

    @DSTransactional(rollbackFor = Exception.class)
    public void createOrderDetails(Long orderId, List<OrderDetailDO> details) {
        details.forEach(detail -> detail.setOrderId(orderId)); // Good：统一补齐外键后一次批量写入
        orderDetailMapper.insertBatch(details);
    }
}
