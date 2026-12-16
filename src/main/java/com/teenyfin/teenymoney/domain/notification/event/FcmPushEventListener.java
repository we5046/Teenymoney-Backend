package com.teenyfin.teenymoney.domain.notification.event;

import com.teenyfin.teenymoney.domain.notification.dto.NotificationMessage;
import com.teenyfin.teenymoney.domain.notification.service.FcmService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class FcmPushEventListener {
    private final FcmService fcmService;

    @Async("fcmTaskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPushRequested(FcmPushEvent event) {
        if (event.fcmToken() != null && !event.fcmToken().isBlank() && event.notificationVO() != null) {
            try {
                NotificationMessage notificationMessage = NotificationMessage.of("티니머니", event.notificationVO().getTitle());
                fcmService.send(fcmService.createMessage(event.fcmToken(), notificationMessage, event.notificationVO()));
            } catch (RuntimeException e) {
                log.error("FCM 비동기 푸시 전송 실패 (notificationId={}, memberId={})",
                        event.notificationVO().getId(), event.notificationVO().getMemberId(), e);
            }
        }
    }

}
