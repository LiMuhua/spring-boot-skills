// ❌ Bad：Service 直接依赖别的模块实现类，还在这里拼 Wrapper

@Service
@RequiredArgsConstructor
public class CrossModuleOrderService {

    private final com.example.inventory.service.StockService stockService; // Bad：跨模块直接依赖实现类，破坏边界
    private final OrderMapper orderMapper;

    @Transactional // Bad：自动路由场景应使用 @DSTransactional
    public List<OrderSummaryRespDTO> listSummary(String status) {
        stockService.reserve(1L);
        return orderMapper.selectList(new LambdaQueryWrapperX<OrderDO>() // Bad：Service 层构造 Wrapper
                .eq(OrderDO::getStatus, status))
                .stream()
                .map(OrderSummaryRespDTO::from)
                .toList();
    }
}
