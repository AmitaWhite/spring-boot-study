package com.example.demo.notes.fail.svc;

import com.example.demo.notes.fail.Probe;
import com.example.demo.notes.fail.mapper.ItemMapper;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ItemService 와 같은 일을 하는데 @Transactional 이 붙어 있다.
 * catch 실험에서 "안쪽에 @Transactional 이 있나 없나"만 바꿔 보려고 둔다.
 */
@Service
public class TxItemService {

    private final ItemMapper mapper;

    public TxItemService(ItemMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public boolean saveAll(long orderId, List<String> skus) {
        Probe.here("TxItemService.saveAll");
        for (String sku : skus) {
            mapper.insert(orderId, sku);
        }
        return true;
    }

    /** @Transactional 이 있고, 실패를 체크 예외(new Exception)로 바꿔 던진다 */
    @Transactional
    public boolean saveAllChecked(long orderId, List<String> skus) throws Exception {
        try {
            for (String sku : skus) {
                mapper.insert(orderId, sku);
            }
            return true;
        } catch (RuntimeException e) {
            throw new Exception("상품 저장 실패", e);
        }
    }

    /** @Transactional 이 있지만 스스로 잡고 false 를 돌려준다 */
    @Transactional
    public boolean saveAllQuietly(long orderId, List<String> skus) {
        try {
            for (String sku : skus) {
                mapper.insert(orderId, sku);
            }
            return true;
        } catch (Exception e) {
            System.out.println("      [TxItemService] 상품 저장 실패");
            return false;
        }
    }
}
