// ❌ Bad：无分页查询全表，排序也缺少稳定性约束

@Service
@RequiredArgsConstructor
public class OrderPageService {

    private final OrderMapper orderMapper;

    public List<OrderDO> listAll(String status) {
        return orderMapper.selectList(new LambdaQueryWrapperX<OrderDO>() // Bad：直接查全表，不适合列表接口
                .eqIfPresent(OrderDO::getStatus, status)
                .orderByDesc(OrderDO::getCreateTime));
    }
}
