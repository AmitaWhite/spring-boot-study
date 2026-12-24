package com.example.demo.notes.fail.svc;

import com.example.demo.notes.fail.Order.ItemStyle;
import com.example.demo.notes.fail.Probe;
import com.example.demo.notes.fail.mapper.ItemMapper;
import java.util.List;
import org.springframework.stereotype.Service;

/** List 를 for 문으로 돌며 한 행씩 저장한다. 실패를 다루는 방식이 셋이다. */
@Service
public class ItemService {

    private final ItemMapper mapper;

    public ItemService(ItemMapper mapper) {
        this.mapper = mapper;
    }

    public boolean saveAll(long orderId, List<String> skus, ItemStyle style) {
        Probe.here("ItemService.saveAll");
        return switch (style) {
            case NO_CATCH -> noCatch(orderId, skus);
            case CATCH_EACH -> catchEach(orderId, skus);
            case CATCH_ALL -> catchAll(orderId, skus);
        };
    }

    private boolean noCatch(long orderId, List<String> skus) {
        for (String sku : skus) {
            mapper.insert(orderId, sku);
        }
        return true;
    }

    private boolean catchEach(long orderId, List<String> skus) {
        for (String sku : skus) {
            try {
                mapper.insert(orderId, sku);
            } catch (Exception e) {
                System.out.println("      [ItemService] " + sku + " 저장 실패, 건너뜀");
            }
        }
        return true;
    }

    private boolean catchAll(long orderId, List<String> skus) {
        try {
            for (String sku : skus) {
                mapper.insert(orderId, sku);
            }
            return true;
        } catch (Exception e) {
            System.out.println("      [ItemService] 상품 저장 실패");
            return false;
        }
    }
}
