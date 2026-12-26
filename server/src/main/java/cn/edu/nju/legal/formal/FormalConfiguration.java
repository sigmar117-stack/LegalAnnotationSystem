package cn.edu.nju.legal.formal;

import cn.edu.nju.legal.auth.*;
import cn.edu.nju.legal.exchange.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.function.Supplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
public class FormalConfiguration {
    @Bean
    FormalTaskController.FormalSessionActor actor(AuthService auth, org.springframework.beans.factory.ObjectProvider<HttpServletRequest> request) {
        return () -> auth.authenticate(SystemDomain.FORMAL, SessionCookies.read(request.getObject(), SystemDomain.FORMAL)).id();
    }

    record Codec(ObjectMapper json) implements MyBatisFormalWorkspaceStore.JsonCodec, MyBatisFormalTaskStore.ReceiptCodec {
        public String encode(Object value) {
            try { return json.writeValueAsString(value); }
            catch (JsonProcessingException e) { throw new IllegalStateException("标注数据序列化失败", e); }
        }
        public <T> T decode(String value, Class<T> type) {
            try { return json.readValue(value, type); }
            catch (JsonProcessingException e) { throw new IllegalStateException("标注记录无法读取", e); }
        }
        public String encode(FormalTask value) { return encode((Object)value); }
        public FormalTask decode(String value) { return decode(value, FormalTask.class); }
    }

    @Bean Codec codec(ObjectMapper json) { return new Codec(json); }

    @Bean
    FormalTaskStore tasks(FormalTaskMapper mapper, PlatformTransactionManager manager, Codec codec) {
        var tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return new MyBatisFormalTaskStore(mapper, new MyBatisFormalTaskStore.TransactionRunner() {
            public <T> T execute(Supplier<T> work) { return tx.execute(status -> work.get()); }
        }, codec);
    }

    @Bean FormalWorkspaceStore drafts(FormalWorkspaceMapper mapper, Codec codec) {
        return new MyBatisFormalWorkspaceStore(mapper, codec);
    }
    @Bean FormalReviewStore reviews(FormalReviewMapper mapper, Codec codec) {
        return new MyBatisFormalReviewStore(mapper, codec);
    }
    @Bean FormalTaskService taskService(FormalTaskStore tasks, FormalPlatformAccess platform, Clock clock) {
        return new FormalTaskService(tasks, platform, clock);
    }
    @Bean FormalWorkspaceService workspaces(FormalTaskStore tasks, FormalWorkspaceStore drafts,
            FormalPlatformAccess platform, FormalAnnotationAccess rules, Clock clock) {
        return new FormalWorkspaceService(tasks, drafts, platform, rules, clock);
    }
    @Bean FormalReviewService reviewService(FormalTaskStore tasks, FormalWorkspaceStore drafts, FormalReviewStore reviews,
            FormalPlatformAccess platform, FormalAnnotationAccess rules, Clock clock) {
        return new FormalReviewService(tasks, drafts, reviews, platform, rules, clock);
    }
    @Bean ExchangeService exchangeService(FormalTaskStore tasks, FormalReviewStore reviews, FormalWorkspaceService workspaces,
            FormalPlatformAccess platform, FormalAnnotationAccess rules, ExchangeMapper mapper, Codec codec, Clock clock) {
        return new ExchangeService(tasks, reviews, workspaces, platform, rules,
            new MyBatisExchangeStore(mapper, codec), new JacksonExchangeJson(), clock);
    }
}
