// ❌ Bad：存在性判断先查全量再内存过滤，浪费数据库和 JVM 资源

@Service
@RequiredArgsConstructor
public class OrderCheckService {

    private final OrderMapper orderMapper;

    public boolean existsByUuidAndStatus(UUID uuid, String status) {
        return orderMapper.selectList(new LambdaQueryWrapperX<OrderDO>() // Bad：为了判断存在性却加载了完整列表
                        .eq(OrderDO::getStatus, status))
                .stream()
                .anyMatch(order -> uuid.equals(order.getUuid()));
    }
}
