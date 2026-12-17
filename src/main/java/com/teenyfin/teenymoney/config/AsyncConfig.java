package com.teenyfin.teenymoney.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.RejectedExecutionHandler;

/**
 * 비동기 이벤트(@Async) 전용 스레드 풀 설정.
 * RootConfig와 동시성 통합/단위 테스트 컨텍스트가 @Import(AsyncConfig.class)로 동일 설정을 공유한다.
 */
@Slf4j
@Configuration
@EnableAsync
public class AsyncConfig {

    /**
     * best-effort 푸시 알림 거부 처리기:
     * - CallerRunsPolicy/AbortPolicy를 쓰면 AFTER_COMMIT 콜백이 호출 스레드를 블로킹하거나
     *   이미 커밋된 호출자에게 TaskRejectedException(HTTP 500)을 전파하므로 절대 사용하지 않는다.
     * - 종료 중 폐기와 큐 포화 폐기를 구분해 경고 로그만 남기고 드롭한다.
     */
    public static RejectedExecutionHandler fcmRejectedExecutionHandler() {
        return (r, pool) -> {
            if (pool.isShutdown()) {
                log.warn("애플리케이션 종료 중 FCM 푸시 작업 폐기 (queued={})", pool.getQueue().size());
            } else {
                log.warn("FCM 비동기 전송 큐 포화로 푸시 작업 폐기 (active={}, queued={})",
                        pool.getActiveCount(), pool.getQueue().size());
            }
        };
    }

    @Bean(name = "fcmTaskExecutor")
    public ThreadPoolTaskExecutor fcmTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        // ThreadPoolTaskExecutor는 queueCapacity가 가득 찬 뒤에야 core -> max로 스레드를 확장한다.
        // QuestDeadlineService 등 대량 마감 배치(최대 2,000건)에서도 16개 스레드가 즉시 병렬 처리하고
        // 큐 포화로 푸시가 유실되지 않도록 core=16, max=32, queue=10,000으로 넉넉히 확보한다.
        executor.setCorePoolSize(16);
        executor.setMaxPoolSize(32);
        executor.setQueueCapacity(10_000);
        executor.setThreadNamePrefix("fcm-push-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.setRejectedExecutionHandler(fcmRejectedExecutionHandler());
        executor.initialize();
        return executor;
    }
}
