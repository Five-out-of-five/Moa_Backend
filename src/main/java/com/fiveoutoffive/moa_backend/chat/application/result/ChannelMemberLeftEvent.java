package com.fiveoutoffive.moa_backend.chat.application.result;

import com.fiveoutoffive.moa_backend.chat.domain.model.ChannelMemberStatus;

/** 채널 토픽 MEMBER_LEFT 의 payload. reason 은 LEFT(스스로 나감) 또는 KICKED(내보내짐). */
public record ChannelMemberLeftEvent(Long accountId, ChannelMemberStatus reason) {
}
