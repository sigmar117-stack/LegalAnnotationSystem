package cn.edu.nju.legal.formal;

/** Formal domain failure. The platform exception handler maps status and code to HTTP. */
public final class FormalProblem extends RuntimeException {
    private final int status;
    private final String code;

    public FormalProblem(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }

    public static FormalProblem forbidden() {
        return new FormalProblem(403, "FORBIDDEN", "当前身份无权访问该资源");
    }

    public static FormalProblem invalid(String message) {
        return new FormalProblem(422, "INVALID_ARGUMENT", message);
    }

    public static FormalProblem conflict(String message) {
        return new FormalProblem(409, "INVALID_STATE", message);
    }
}
