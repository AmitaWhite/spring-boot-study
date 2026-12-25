package com.example.demo.notes.valid;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.validation.annotation.Validated;

/**
 * 10-1: 서비스 계층에서 검증할 때 — 인터페이스와 구현 중 어디에 제약을 다나.
 */
public final class Service {

    private Service() {
    }

    public record JoinReq(@NotBlank String email) {
    }

    // ---- Hibernate Validator 를 직접 부를 때(메서드 검증) ----

    /** 인터페이스에만 @Valid */
    public interface OnlyIface {
        void join(@Valid JoinReq r);
    }

    public static class OnlyIfaceImpl implements OnlyIface {
        @Override
        public void join(JoinReq r) {
        }
    }

    /** 구현에만 @Valid */
    public interface OnlyImplApi {
        void join(JoinReq r);
    }

    public static class OnlyImpl implements OnlyImplApi {
        @Override
        public void join(@Valid JoinReq r) {
        }
    }

    /** 둘 다 @NotNull */
    public interface BothApi {
        void find(@NotNull Long id);
    }

    public static class Both implements BothApi {
        @Override
        public void find(@NotNull Long id) {
        }
    }

    // ---- Spring 의 @Validated 빈 ----

    public interface MemberService {
        String join(JoinReq r);

        String joinAll(List<JoinReq> rs);
    }

    /** 인터페이스에는 @Valid 가 없고, 구현에만 있다 */
    @Validated
    public static class MemberServiceImpl implements MemberService {
        @Override
        public String join(@Valid JoinReq r) {
            return "가입: " + r.email();
        }

        @Override
        public String joinAll(List<JoinReq> rs) {
            rs.forEach(this::join);
            return "모두 가입";
        }
    }

    public interface PlainService {
        String join(@Valid JoinReq r);

        String joinAll(List<JoinReq> rs);
    }

    /** 인터페이스와 구현 모두 @Valid. joinAll 은 안에서 this.join 을 부른다 */
    @Validated
    public static class PlainServiceImpl implements PlainService {
        @Override
        public String join(@Valid JoinReq r) {
            return "가입: " + r.email();
        }

        @Override
        public String joinAll(List<JoinReq> rs) {
            rs.forEach(this::join);
            return "모두 가입";
        }
    }
}
