package com.teenyfin.teenymoney.domain.notification.event;

import com.google.firebase.messaging.Message;
import com.teenyfin.teenymoney.config.AsyncConfig;
import com.teenyfin.teenymoney.domain.notification.dto.NotificationMessage;
import com.teenyfin.teenymoney.domain.notification.service.FcmService;
import com.teenyfin.teenymoney.domain.notification.vo.NotificationReferenceType;
import com.teenyfin.teenymoney.domain.notification.vo.NotificationVO;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class FcmPushEventListenerTest {

    private NotificationVO sampleVo() {
        return NotificationVO.builder()
                .id(1L)
                .memberId(10L)
                .title("퀘스트 완료")
                .content("보상이 도착했어요")
                .referenceType(NotificationReferenceType.QUEST)
                .referenceId(100L)
                .build();
    }

    @Test
    void onPushRequestedSendsFcmWhenTokenAndVoPresent() {
        FcmService fcmService = mock(FcmService.class);
        Message dummy = Message.builder().setToken("token-123").build();
        NotificationVO vo = sampleVo();
        when(fcmService.createMessage(eq("token-123"), any(NotificationMessage.class), eq(vo)))
                .thenReturn(dummy);

        FcmPushEventListener listener = new FcmPushEventListener(fcmService);
        listener.onPushRequested(new FcmPushEvent("token-123", vo));

        verify(fcmService, times(1)).send(dummy);
    }

    @Test
    void onPushRequestedSkipsWhenTokenNullOrBlankOrVoNull() {
        FcmService fcmService = mock(FcmService.class);
        FcmPushEventListener listener = new FcmPushEventListener(fcmService);

        listener.onPushRequested(new FcmPushEvent(null, sampleVo()));
        listener.onPushRequested(new FcmPushEvent("   ", sampleVo()));
        listener.onPushRequested(new FcmPushEvent("token-123", null));

        verifyNoInteractions(fcmService);
    }

    @Test
    void toStringMasksFcmToken() {
        FcmPushEvent event = new FcmPushEvent("secret-fcm-token-value", sampleVo());

        assertThat(event.toString())
                .doesNotContain("secret-fcm-token-value")
                .contains("fcmToken=***")
                .contains("notificationId=1");
    }

    @Test
    void sendsAsyncAfterTransactionCommit() throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> threadName = new AtomicReference<>();

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(AsyncTxTestConfig.class)) {
            FcmService fcmService = ctx.getBean(FcmService.class);
            Message dummy = Message.builder().setToken("token-commit").build();
            when(fcmService.createMessage(eq("token-commit"), any(), any())).thenReturn(dummy);
            doAnswer(inv -> {
                threadName.set(Thread.currentThread().getName());
                latch.countDown();
                return null;
            }).when(fcmService).send(dummy);

            TransactionTemplate txTemplate = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
            NotificationVO vo = sampleVo();

            txTemplate.executeWithoutResult(status -> {
                ctx.publishEvent(new FcmPushEvent("token-commit", vo));
                // 커밋 전에는 FCM이 발송되지 않아야 한다
                verify(fcmService, never()).send(any());
            });

            assertThat(latch.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(threadName.get()).startsWith("fcm-push-");
            verify(fcmService, times(1)).send(dummy);
        }
    }

    @Test
    void doesNotSendWhenTransactionRollsBack() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(AsyncTxTestConfig.class)) {
            FcmService fcmService = ctx.getBean(FcmService.class);
            TransactionTemplate txTemplate = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
            NotificationVO vo = sampleVo();

            txTemplate.executeWithoutResult(status -> {
                ctx.publishEvent(new FcmPushEvent("token-rollback", vo));
                status.setRollbackOnly();
            });

            verify(fcmService, never()).send(any());
        }
    }

    @Test
    void sendsAsyncWhenPublishedOutsideTransactionFallbackExecution() throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> threadName = new AtomicReference<>();

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(AsyncTxTestConfig.class)) {
            FcmService fcmService = ctx.getBean(FcmService.class);
            Message dummy = Message.builder().setToken("token-fallback").build();
            when(fcmService.createMessage(eq("token-fallback"), any(), any())).thenReturn(dummy);
            doAnswer(inv -> {
                threadName.set(Thread.currentThread().getName());
                latch.countDown();
                return null;
            }).when(fcmService).send(dummy);

            ctx.publishEvent(new FcmPushEvent("token-fallback", sampleVo()));

            assertThat(latch.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(threadName.get()).startsWith("fcm-push-");
            verify(fcmService, times(1)).send(dummy);
        }
    }

    @Test
    void listenerExceptionDoesNotPropagateToCallerAfterCommit() throws Exception {
        CountDownLatch latch = new CountDownLatch(1);

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(AsyncTxTestConfig.class)) {
            FcmService fcmService = ctx.getBean(FcmService.class);
            Message dummy = Message.builder().setToken("token-error").build();
            when(fcmService.createMessage(eq("token-error"), any(), any())).thenReturn(dummy);
            doAnswer(inv -> {
                latch.countDown();
                throw new RuntimeException("FCM boom");
            }).when(fcmService).send(dummy);

            TransactionTemplate txTemplate = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
            NotificationVO vo = sampleVo();

            assertThatCode(() -> txTemplate.executeWithoutResult(status ->
                    ctx.publishEvent(new FcmPushEvent("token-error", vo))))
                    .doesNotThrowAnyException();

            assertThat(latch.await(3, TimeUnit.SECONDS)).isTrue();
            verify(fcmService, times(1)).send(dummy);
        }
    }

    @Test
    void rejectedTaskDoesNotPropagateExceptionToCommittedCaller() throws Exception {
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(TightQueueAsyncTxConfig.class)) {
            FcmService fcmService = ctx.getBean(FcmService.class);
            Message dummy = Message.builder().setToken("token-full").build();
            when(fcmService.createMessage(eq("token-full"), any(), any())).thenReturn(dummy);
            doAnswer(inv -> {
                firstStarted.countDown();
                releaseFirst.await(3, TimeUnit.SECONDS);
                return null;
            }).when(fcmService).send(dummy);

            TransactionTemplate txTemplate = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
            NotificationVO vo = sampleVo();

            // 유일한 워커 스레드 1개를 점유해 queueCapacity=0 풀을 포화 상태로 만든다
            txTemplate.executeWithoutResult(status ->
                    ctx.publishEvent(new FcmPushEvent("token-full", vo)));
            assertThat(firstStarted.await(3, TimeUnit.SECONDS)).isTrue();

            // 풀이 포화된 상태에서 afterCommit 이벤트가 거부돼도 커밋 호출자에게 TaskRejectedException이 전파되면 안 된다
            assertThatCode(() -> txTemplate.executeWithoutResult(status ->
                    ctx.publishEvent(new FcmPushEvent("token-full", vo))))
                    .doesNotThrowAnyException();

            releaseFirst.countDown();
            verify(fcmService, times(1)).send(dummy);
        }
    }

    private static PlatformTransactionManager inMemoryTransactionManager() {
        return new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) {
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
            }
        };
    }

    @Configuration
    @Import(AsyncConfig.class)
    @EnableTransactionManagement
    static class AsyncTxTestConfig {

        @Bean
        public FcmService fcmService() {
            return mock(FcmService.class);
        }

        @Bean
        public FcmPushEventListener fcmPushEventListener(FcmService fcmService) {
            return new FcmPushEventListener(fcmService);
        }

        @Bean
        public PlatformTransactionManager transactionManager() {
            return inMemoryTransactionManager();
        }
    }

    @Configuration
    @EnableAsync
    @EnableTransactionManagement
    static class TightQueueAsyncTxConfig {

        @Bean
        public FcmService fcmService() {
            return mock(FcmService.class);
        }

        @Bean
        public FcmPushEventListener fcmPushEventListener(FcmService fcmService) {
            return new FcmPushEventListener(fcmService);
        }

        @Bean(name = "fcmTaskExecutor")
        public ThreadPoolTaskExecutor fcmTaskExecutor() {
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(1);
            executor.setMaxPoolSize(1);
            executor.setQueueCapacity(0);
            executor.setThreadNamePrefix("fcm-tight-");
            executor.setRejectedExecutionHandler(AsyncConfig.fcmRejectedExecutionHandler());
            executor.initialize();
            return executor;
        }

        @Bean
        public PlatformTransactionManager transactionManager() {
            return inMemoryTransactionManager();
        }
    }
}
