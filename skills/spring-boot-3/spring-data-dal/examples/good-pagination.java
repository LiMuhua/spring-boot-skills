// ✅ Good：分页查询并使用稳定排序键

@Service
@RequiredArgsConstructor
public class OrderPageService {

    private final OrderMapper orderMapper;

    public PageResult<OrderDO> page(OrderPageReqVO reqVO) {
        Page<OrderDO> page = new Page<>(reqVO.getPageNo(), reqVO.getPageSize()); // Good：明确分页边界
        Page<OrderDO> result = orderMapper.selectPage(page,
                new LambdaQueryWrapperX<OrderDO>()
                        .eqIfPresent(OrderDO::getStatus, reqVO.getStatus())
                        .orderByDesc(OrderDO::getCreateTime) // Good：主排序
                        .orderByDesc(OrderDO::getId));       // Good：追加主键作为次级排序，保证稳定
        return new PageResult<>(result.getRecords(), result.getTotal());
    }
}
