package com.fiveoutoffive.moa_backend.chat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.fiveoutoffive.moa_backend.chat.application.result.ChannelMemberLeftEvent;
import com.fiveoutoffive.moa_backend.chat.application.result.ChannelMemberResponse;
import com.fiveoutoffive.moa_backend.chat.domain.model.ChannelMemberStatus;
import com.fiveoutoffive.moa_backend.global.websocket.RealtimePublisher;
import com.fiveoutoffive.moa_backend.support.Be2ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatcher;
import org.mockito.InOrder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 채널 참여자 변동이 채널 토픽(/topic/channels/{id})에 MEMBER_JOINED·MEMBER_INVITED·MEMBER_LEFT 로 나가는지 확인한다. */
class ChannelMemberEventTest extends Be2ApiTestSupport {

    @MockitoSpyBean
    RealtimePublisher realtime;

    @Test
    void 공개_채널에_참여하면_MEMBER_JOINED_나가면_MEMBER_LEFT_LEFT() throws Exception {
        Member owner = newMember("채널방장");
        Member member = newMember("참여자");
        Long roomId = newRoom(owner, member);
        String channels = "/rooms/" + roomId + "/channels";
        Long channelId = post(owner, channels, "{\"name\":\"공개\",\"channelType\":\"PUBLIC\"}").ok().id("$.data.channelId");

        post(member, channels + "/" + channelId + "/join").ok();
        verify(realtime).toChannel(eq(channelId), eq("MEMBER_JOINED"), argThat(memberOf(member, ChannelMemberStatus.JOINED)));

        post(member, channels + "/" + channelId + "/leave").ok();
        // 나간 본인 화면에도 도착하도록 구독 해제보다 먼저 등록한다.
        InOrder order = inOrder(realtime);
        order.verify(realtime).toChannel(eq(channelId), eq("MEMBER_LEFT"), eq(new ChannelMemberLeftEvent(member.id(), ChannelMemberStatus.LEFT)));
        order.verify(realtime).unsubscribe(member.id(), "/topic/channels/" + channelId);
    }

    @Test
    void 초대하면_MEMBER_INVITED_수락하면_MEMBER_JOINED_내보내면_MEMBER_LEFT_KICKED() throws Exception {
        Member owner = newMember("채널방장");
        Member member = newMember("초대받는사람");
        Long roomId = newRoom(owner, member);
        String channels = "/rooms/" + roomId + "/channels";
        Long channelId = post(owner, channels, "{\"name\":\"비공개\",\"channelType\":\"PRIVATE\"}").ok().id("$.data.channelId");

        post(owner, channels + "/" + channelId + "/members", "{\"accountIds\":[" + member.id() + "]}").ok();
        verify(realtime).toChannel(eq(channelId), eq("MEMBER_INVITED"), argThat(memberOf(member, ChannelMemberStatus.INVITED)));
        verify(realtime, never()).toChannel(eq(channelId), eq("MEMBER_JOINED"), argThat(memberOf(member, ChannelMemberStatus.JOINED)));

        post(member, channels + "/" + channelId + "/accept-invitation").ok();
        verify(realtime).toChannel(eq(channelId), eq("MEMBER_JOINED"), argThat(memberOf(member, ChannelMemberStatus.JOINED)));

        delete(owner, channels + "/" + channelId + "/members/" + member.id()).ok();
        verify(realtime).toChannel(channelId, "MEMBER_LEFT", new ChannelMemberLeftEvent(member.id(), ChannelMemberStatus.KICKED));
    }

    @Test
    void 방에_들어오면_전체_채널에_MEMBER_JOINED_방에서_내보내면_참여중인_채널마다_MEMBER_LEFT() throws Exception {
        Member owner = newMember("방장");
        Member joiner = newMember("새멤버");
        Long roomId = newRoom(owner);
        Long defaultChannelId = jdbc.queryForObject("SELECT id FROM chat_channel WHERE room_id = ? AND is_default", Long.class, roomId);

        String code = get(owner, "/rooms/" + roomId + "/invite-link").ok().read("$.data.inviteCode");
        Long requestId = post(joiner, "/invites/" + code + "/join-requests").ok().id("$.data.requestId");
        post(owner, "/rooms/" + roomId + "/join-requests/" + requestId + "/approve").ok();
        verify(realtime).toChannel(eq(defaultChannelId), eq("MEMBER_JOINED"), argThat(memberOf(joiner, ChannelMemberStatus.JOINED)));

        String channels = "/rooms/" + roomId + "/channels";
        Long joinedChannelId = post(owner, channels, "{\"name\":\"참여중\",\"channelType\":\"PUBLIC\"}").ok().id("$.data.channelId");
        post(joiner, channels + "/" + joinedChannelId + "/join").ok();
        Long leftChannelId = post(owner, channels, "{\"name\":\"이미나감\",\"channelType\":\"PUBLIC\"}").ok().id("$.data.channelId");
        post(joiner, channels + "/" + leftChannelId + "/join").ok();
        post(joiner, channels + "/" + leftChannelId + "/leave").ok();

        delete(owner, "/rooms/" + roomId + "/members/" + joiner.id()).ok();

        ChannelMemberLeftEvent kicked = new ChannelMemberLeftEvent(joiner.id(), ChannelMemberStatus.KICKED);
        verify(realtime).toChannel(defaultChannelId, "MEMBER_LEFT", kicked);
        verify(realtime).toChannel(joinedChannelId, "MEMBER_LEFT", kicked);
        // 이미 나간 채널은 참여자 목록이 바뀌지 않으므로 다시 보내지 않는다.
        verify(realtime, never()).toChannel(eq(leftChannelId), eq("MEMBER_LEFT"), eq(kicked));
        verify(realtime).toChannel(eq(leftChannelId), eq("MEMBER_LEFT"), any(ChannelMemberLeftEvent.class));
    }

    private static ArgumentMatcher<Object> memberOf(Member who, ChannelMemberStatus status) {
        return payload -> payload instanceof ChannelMemberResponse r
                && r.accountId().equals(who.id()) && r.status() == status && who.name().equals(r.displayName());
    }
}
