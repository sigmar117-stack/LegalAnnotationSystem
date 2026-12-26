package cn.edu.nju.legal.exchange;

import cn.edu.nju.legal.formal.FormalProblem;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

public final class JacksonExchangeJson implements ExchangeJson {
    private final ObjectMapper mapper;

    public JacksonExchangeJson() {
        mapper = JsonMapper.builder().addModule(new JavaTimeModule())
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();
    }

    @Override public byte[] encode(Object value) {
        try { return mapper.writeValueAsBytes(value); }
        catch (IOException e) { throw new IllegalStateException("Exchange JSON serialization failed", e); }
    }

    @Override public ExchangeData.ExchangeFile decode(byte[] bytes) {
        try {
            String content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (content.startsWith("\uFEFF")) content = content.substring(1);
            ExchangeData.ExchangeFile file = mapper.readValue(content, ExchangeData.ExchangeFile.class);
            if (file == null) throw FormalProblem.invalid("交换文件不能为空");
            return file;
        } catch (IOException | IllegalArgumentException e) {
            throw FormalProblem.invalid("交换文件不是有效的 JSON 结构");
        }
    }
}
