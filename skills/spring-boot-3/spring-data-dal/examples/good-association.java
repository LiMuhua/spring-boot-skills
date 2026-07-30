// ✅ Good：DO 只保留外键，关联维护显式执行

@Mapper
public interface OrderDetailMapper extends BaseMapperX<OrderDetailDO> {

    default int deleteByOrderId(Long orderId) {
        return delete(new LambdaQueryWrapperX<OrderDetailDO>() // Good：删除条件在 Mapper 中封装
                .eq(OrderDetailDO::getOrderId, orderId));
    }
}

@Service
@RequiredArgsConstructor
public class OrderCommandService {

    private final OrderMapper orderMapper;
    private final OrderDetailMapper orderDetailMapper;

    @DSTransactional(rollbackFor = Exception.class)
    public void deleteOrder(Long orderId) {
        if (orderMapper.deleteById(orderId) == 0) { // Good：先确认主表存在
            throw exception(ORDER_NOT_EXISTS);
        }
        orderDetailMapper.deleteByOrderId(orderId); // Good：关联删除显式执行，不依赖级联
    }
}
