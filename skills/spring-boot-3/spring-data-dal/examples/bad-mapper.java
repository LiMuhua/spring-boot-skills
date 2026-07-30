// ❌ Bad：SQL 条件在 Service 中构造，违反“SQL 只在 Mapper 产生”

@Service
@RequiredArgsConstructor
public class OrderQueryService {

    private final OrderMapper orderMapper;

    public List<OrderDO> listByStatus(String status) {
        return orderMapper.selectList(new LambdaQueryWrapperX<OrderDO>() // Bad：Service 层不应构造 Wrapper
                .eq(OrderDO::getStatus, status)
                .orderByDesc(OrderDO::getCreateTime));
    }
}

@Mapper
public interface OrderMapper extends BaseMapper<OrderDO> {
}
