// ✅ Good：跨模块只用暴露的 API，SQL 仍然留在 Mapper

@Service
@RequiredArgsConstructor
public class CrossModuleOrderService {

    private final com.example.inventory.api.StockApi stockApi;
    private final OrderMapper orderMapper;
    private final TaskScheduler taskScheduler;

    @DSTransactional // Good：自动路由场景使用专用事务注解
    public List<OrderSummaryRespDTO> listSummary(String status) {
        stockApi.reserve(1L);
        return orderMapper.selectSummaryList(status); // Good：复杂 SQL 下沉到 Mapper
    }

    public void refreshAsync(Long orderId) {
        taskScheduler.schedule(
                DataSourceContextUtils.wrapRunnable(() -> orderMapper.selectById(orderId)), // Good：显式传递数据源上下文
                Instant.now().plusSeconds(1));
    }
}
