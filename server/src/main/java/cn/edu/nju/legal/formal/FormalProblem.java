package cn.edu.nju.legal.formal;

/** Formal domain failure. The platform exception handler maps status and code to HTTP. */
public final class FormalProblem extends RuntimeException {
    private final int status;
    private final String code;
    private final java.util.List<FormalWorkspace.Issue> issues;
    private final Long currentRev;
    private final Long sourceSetRev;

    public FormalProblem(int status, String code, String message) {
        this(status, code, message, java.util.List.of(), null);
    }

    public FormalProblem(int status, String code, String message,
                         java.util.List<FormalWorkspace.Issue> issues, Long currentRev) {
        this(status, code, message, issues, currentRev, null);
    }

    public FormalProblem(int status, String code, String message,
                         java.util.List<FormalWorkspace.Issue> issues, Long currentRev, Long sourceSetRev) {
        super(message);
        this.status = status;
        this.code = code;
        this.issues = java.util.List.copyOf(issues);
        this.currentRev = currentRev;
        this.sourceSetRev = sourceSetRev;
    }

    public int status() { return status; }
    public String code() { return code; }
    public java.util.List<FormalWorkspace.Issue> issues() { return issues; }
    public Long currentRev() { return currentRev; }
    public Long sourceSetRev() { return sourceSetRev; }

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
