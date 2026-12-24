package cn.edu.nju.legal.common;

public final class ApiResponse {
    private ApiResponse() {
    }

    public record Success<T>(boolean ok, T data) {
        public static <T> Success<T> of(T data) {
            return new Success<>(true, data);
        }
    }
}
