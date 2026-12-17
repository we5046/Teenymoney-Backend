package com.teenyfin.teenymoney.domain.notification.event;

import com.teenyfin.teenymoney.domain.notification.vo.NotificationVO;

public record FcmPushEvent(String fcmToken, NotificationVO notificationVO) {

    @Override
    public String toString() {
        return "FcmPushEvent[fcmToken=***, notificationId="
                + (notificationVO == null ? null : notificationVO.getId()) + "]";
    }
}
