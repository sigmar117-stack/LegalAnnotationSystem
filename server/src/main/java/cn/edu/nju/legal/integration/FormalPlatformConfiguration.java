package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.auth.AuthService;
import cn.edu.nju.legal.auth.SessionCookies;
import cn.edu.nju.legal.auth.SystemDomain;
import cn.edu.nju.legal.common.AuditService;
import cn.edu.nju.legal.document.DocumentService;
import cn.edu.nju.legal.exchange.ExchangeMapper;
import cn.edu.nju.legal.exchange.ExchangeService;
import cn.edu.nju.legal.exchange.JacksonExchangeJson;
import cn.edu.nju.legal.exchange.MyBatisExchangeStore;
import cn.edu.nju.legal.formal.FormalAnnotationAccess;
import cn.edu.nju.legal.formal.FormalPlatformAccess;
import cn.edu.nju.legal.formal.FormalReviewMapper;
import cn.edu.nju.legal.formal.FormalReviewService;
import cn.edu.nju.legal.formal.FormalReviewStore;
import cn.edu.nju.legal.formal.FormalTask;
import cn.edu.nju.legal.formal.FormalTaskController;
import cn.edu.nju.legal.formal.FormalTaskMapper;
import cn.edu.nju.legal.formal.FormalTaskService;
import cn.edu.nju.legal.formal.FormalTaskStore;
import cn.edu.nju.legal.formal.FormalWorkspaceMapper;
import cn.edu.nju.legal.formal.FormalWorkspaceService;
import cn.edu.nju.legal.formal.FormalWorkspaceStore;
import cn.edu.nju.legal.formal.MyBatisFormalReviewStore;
import cn.edu.nju.legal.formal.MyBatisFormalTaskStore;
import cn.edu.nju.legal.formal.MyBatisFormalWorkspaceStore;
import cn.edu.nju.legal.team.MemberHandoffGuard;
import cn.edu.nju.legal.team.TeamAccess;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.function.Supplier;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
class FormalPlatformConfiguration {
    @Bean
    FormalPlatformAccess formalPlatformAccess(TeamAccess teams, DocumentService documents, AuditService audit,
                                              cn.edu.nju.legal.annotation.GuideRegistry guides) {
        return new FormalPlatformAdapter(teams, documents, audit,guides);
    }

    @Bean
    FormalTaskController.FormalSessionActor formalSessionActor(AuthService auth,
                                                               ObjectProvider<HttpServletRequest> requests) {
        return () -> {
            HttpServletRequest request = requests.getIfAvailable();
            String cookie = request == null ? null : SessionCookies.read(request, SystemDomain.FORMAL);
            return auth.authenticate(SystemDomain.FORMAL, cookie).id();
        };
    }

    @Bean
    MyBatisFormalWorkspaceStore.JsonCodec formalJsonCodec(ObjectMapper mapper) {
        return new MyBatisFormalWorkspaceStore.JsonCodec() {
            @Override
            public String encode(Object value) {
                try {
                    return mapper.writeValueAsString(value);
                } catch (JsonProcessingException e) {
                    throw new IllegalStateException("Cannot encode formal data", e);
                }
            }

            @Override
            public <T> T decode(String json, Class<T> type) {
                try {
                    return mapper.readValue(json, type);
                } catch (JsonProcessingException e) {
                    throw new IllegalStateException("Cannot decode formal data", e);
                }
            }
        };
    }

    @Bean
    FormalTaskStore formalTaskStore(SqlSessionTemplate sessions, PlatformTransactionManager transactions,
                                    MyBatisFormalWorkspaceStore.JsonCodec codec) {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        var runner = new MyBatisFormalTaskStore.TransactionRunner() {
            @Override
            public <T> T execute(Supplier<T> work) {
                return tx.execute(status -> work.get());
            }
        };
        var receipts = new MyBatisFormalTaskStore.ReceiptCodec() {
            @Override public String encode(FormalTask task) { return codec.encode(task); }
            @Override public FormalTask decode(String json) { return codec.decode(json, FormalTask.class); }
        };
        return new MyBatisFormalTaskStore(sessions.getMapper(FormalTaskMapper.class), runner, receipts);
    }

    @Bean
    FormalTaskService formalTaskService(FormalTaskStore tasks, FormalPlatformAccess platform, Clock clock) {
        return new FormalTaskService(tasks, platform, clock);
    }

    @Bean
    FormalWorkspaceStore formalWorkspaceStore(SqlSessionTemplate sessions, MyBatisFormalWorkspaceStore.JsonCodec codec) {
        return new MyBatisFormalWorkspaceStore(sessions.getMapper(FormalWorkspaceMapper.class), codec);
    }

    @Bean
    FormalReviewStore formalReviewStore(SqlSessionTemplate sessions, MyBatisFormalWorkspaceStore.JsonCodec codec) {
        return new MyBatisFormalReviewStore(sessions.getMapper(FormalReviewMapper.class), codec);
    }

    @Bean
    FormalWorkspaceService formalWorkspaceService(FormalTaskStore tasks, FormalWorkspaceStore workspace,
                                                  FormalPlatformAccess platform, FormalAnnotationAccess rules, Clock clock) {
        return new FormalWorkspaceService(tasks, workspace, platform, rules, clock);
    }

    @Bean
    FormalReviewService formalReviewService(FormalTaskStore tasks, FormalWorkspaceStore workspace,
                                           FormalReviewStore review, FormalPlatformAccess platform,
                                           FormalAnnotationAccess rules, Clock clock) {
        return new FormalReviewService(tasks, workspace, review, platform, rules, clock);
    }

    @Bean
    ExchangeService exchangeService(FormalTaskStore tasks, FormalReviewStore review, FormalWorkspaceService workspace,
                                    FormalPlatformAccess platform, FormalAnnotationAccess rules, SqlSessionTemplate sessions,
                                    MyBatisFormalWorkspaceStore.JsonCodec codec, Clock clock) {
        var exports = new MyBatisExchangeStore(sessions.getMapper(ExchangeMapper.class), codec);
        return new ExchangeService(tasks, review, workspace, platform, rules, exports, new JacksonExchangeJson(), clock);
    }

    @Bean
    MemberHandoffGuard formalMemberHandoffGuard(FormalTaskService tasks) {
        return new FormalMemberHandoffGuard(tasks);
    }
}
