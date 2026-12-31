package cn.edu.nju.legal.exchange;

/** Dedicated snake_case UTF-8 exchange codec; the REST envelope continues to use camelCase. */
public interface ExchangeJson {
    byte[] encode(Object value);
    ExchangeData.ExchangeFile decode(byte[] bytes);
}
