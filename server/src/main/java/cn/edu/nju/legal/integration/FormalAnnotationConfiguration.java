package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.exchange.ExchangeMapper;
import cn.edu.nju.legal.exchange.ExchangeService;
import cn.edu.nju.legal.exchange.JacksonExchangeJson;
import cn.edu.nju.legal.exchange.MyBatisExchangeStore;
import cn.edu.nju.legal.formal.FormalAnnotationAccess;
import cn.edu.nju.legal.formal.FormalPlatformAccess;
import cn.edu.nju.legal.formal.FormalReviewMapper;
import cn.edu.nju.legal.formal.FormalReviewService;
import cn.edu.nju.legal.formal.FormalReviewStore;
import cn.edu.nju.legal.formal.FormalTaskStore;
import cn.edu.nju.legal.formal.FormalWorkspaceMapper;
import cn.edu.nju.legal.formal.FormalWorkspaceService;
import cn.edu.nju.legal.formal.FormalWorkspaceStore;
import cn.edu.nju.legal.formal.MyBatisFormalReviewStore;
import cn.edu.nju.legal.formal.MyBatisFormalWorkspaceStore;
import java.time.Clock;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("formal-annotation")
class FormalAnnotationConfiguration {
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
}
