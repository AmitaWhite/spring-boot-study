package com.example.demo.notes.lifecycle;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 브라우저에서 컨테이너 내부를 들여다보기 위한 학습용 엔드포인트.
 *
 * GET /lifecycle/scope      싱글톤 vs 프로토타입 인스턴스 비교
 * GET /lifecycle/bean-info  주입된 객체의 실제 런타임 타입
 * GET /lifecycle/beans      컨테이너에 등록된 우리 프로젝트 빈 목록
 */
@RestController
@RequestMapping("/lifecycle")
public class LifecycleController {

    private final SingletonCounter singletonCounter;
    private final LifecycleDemoBean lifecycleDemoBean;
    private final ApplicationContext applicationContext;

    /**
     * prototype 빈을 필드로 직접 주입받으면 컨트롤러가 만들어질 때 딱 한 번만 주입되어
     * 사실상 싱글톤처럼 굳어버린다. 매 호출마다 새 인스턴스를 받으려면
     * ObjectProvider로 "필요한 시점에 꺼내오는" 형태여야 한다.
     */
    private final ObjectProvider<PrototypeCounter> prototypeProvider;

    public LifecycleController(SingletonCounter singletonCounter,
            LifecycleDemoBean lifecycleDemoBean,
            ApplicationContext applicationContext,
            ObjectProvider<PrototypeCounter> prototypeProvider) {
        this.singletonCounter = singletonCounter;
        this.lifecycleDemoBean = lifecycleDemoBean;
        this.applicationContext = applicationContext;
        this.prototypeProvider = prototypeProvider;
    }

    @GetMapping("/scope")
    public Map<String, Object> scope() {
        PrototypeCounter first = prototypeProvider.getObject();
        PrototypeCounter second = prototypeProvider.getObject();

        Map<String, Object> singleton = new LinkedHashMap<>();
        singleton.put("instanceId", singletonCounter.getInstanceId());
        singleton.put("identityHashCode", singletonCounter.getIdentityHashCode());
        singleton.put("hitCount", singletonCounter.hit());
        singleton.put("설명", "새로고침해도 identityHashCode가 그대로다. hitCount는 계속 누적된다.");

        Map<String, Object> prototype = new LinkedHashMap<>();
        prototype.put("첫번째_instanceId", first.getInstanceId());
        prototype.put("첫번째_identityHashCode", first.getIdentityHashCode());
        prototype.put("두번째_instanceId", second.getInstanceId());
        prototype.put("두번째_identityHashCode", second.getIdentityHashCode());
        prototype.put("같은객체인가", first == second);
        prototype.put("지금까지_생성된_총개수", PrototypeCounter.getTotalCreated());
        prototype.put("설명", "한 번의 요청 안에서 두 번 꺼냈을 뿐인데 서로 다른 객체다.");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("singleton", singleton);
        result.put("prototype", prototype);
        return result;
    }

    @GetMapping("/bean-info")
    public Map<String, Object> beanInfo() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("빈이름", lifecycleDemoBean.getBeanName());
        result.put("주입된_CoffeeRepository의_실제타입", lifecycleDemoBean.getRepositoryRuntimeType());
        result.put("설명", "CoffeeRepository는 인터페이스일 뿐인데 값이 들어있다. "
                + "Spring Data JPA가 런타임에 구현체를 만들어 등록했기 때문이다.");
        return result;
    }

    @GetMapping("/beans")
    public Map<String, Object> beans() {
        Map<String, Object> ours = new LinkedHashMap<>();
        for (String name : applicationContext.getBeanDefinitionNames()) {
            Class<?> type = applicationContext.getType(name);
            if (type != null && type.getName().startsWith("com.example.demo")) {
                ours.put(name, type.getName());
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("전체_빈_개수", applicationContext.getBeanDefinitionNames().length);
        result.put("우리가_만든_빈", ours);
        result.put("설명", "전체 개수 중 대부분은 자동 설정(@EnableAutoConfiguration)이 등록한 것이다.");
        return result;
    }
}
