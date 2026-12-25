package com.example.demo.notes.fail;

/** 호출 하나를 돌리고 "정상 반환" 또는 "예외 이름: 메시지 첫 줄"로 줄인다 */
public final class Out {

    private Out() {}

    public interface Call {
        void run() throws Exception;
    }

    public static String result(Call c) {
        try {
            c.run();
            return "정상 반환";
        } catch (Exception e) {
            return describe(e);
        }
    }

    public static String describe(Throwable e) {
        String msg = e.getMessage() == null
                ? ""
                : e.getMessage().strip().lines().findFirst().orElse("");
        if (msg.startsWith("###")) {
            msg = ""; // MyBatis 메시지는 여러 줄이라 이름만
        }
        if (msg.length() > 80) {
            msg = msg.substring(0, 80) + "…";
        }
        return e.getClass().getSimpleName() + (msg.isEmpty() ? "" : ": " + msg);
    }
}
