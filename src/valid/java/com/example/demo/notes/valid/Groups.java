package com.example.demo.notes.valid;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Size;
import jakarta.validation.groups.Default;

/**
 * 5-1: 등록과 수정에서 다르게 — 검증 그룹.
 * 두 DTO 는 그룹 인터페이스가 Default 를 상속하느냐만 다르다.
 */
public final class Groups {

    private Groups() {
    }

    /** Default 를 상속하지 않는 그룹 */
    public interface OnCreate {
    }

    public interface OnUpdate {
    }

    /** Default 를 상속하는 그룹 */
    public interface OnCreateD extends Default {
    }

    public interface OnUpdateD extends Default {
    }

    public record PostReq(
            @Null(groups = OnCreate.class) @NotNull(groups = OnUpdate.class) Long id,
            @NotBlank @Size(max = 100) String title) {          // groups 를 안 썼다 = Default
    }

    public record PostReqD(
            @Null(groups = OnCreateD.class) @NotNull(groups = OnUpdateD.class) Long id,
            @NotBlank @Size(max = 100) String title) {
    }
}
