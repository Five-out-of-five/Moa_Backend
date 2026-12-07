package com.fiveoutoffive.moa_backend.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.fiveoutoffive.moa_backend.chat.application.result.ChannelResponse;
import com.fiveoutoffive.moa_backend.global.websocket.RealtimePublisher;
import com.fiveoutoffive.moa_backend.support.Be2ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 채널 생성자가 채널·방에서 빠지면 남은 참여자 중 가장 먼저 들어온 사람에게 관리 권한이 넘어가는지 확인한다. */
class ChannelCreatorHandOverTest extends Be2ApiTestSupport {

    @MockitoSpyBean
    RealtimePublisher realtime;

    @Test
    void 비공개_채널_생성자가_나가면_먼저_들어온_참여자가_생성자가_된다() throws Exception {
        Member roomOwner = newMember("방장");
        Member creator = newMember("채널생성자");
        Member first = newMember("먼저수락");
        Member second = newMember("나중수락");
        Long roomId = newRoom(roomOwner, creator, first, second);
        String channels = "/rooms/" + roomId + "/channels";
        Long channelId = post(creator, channels, "{\"name\":\"비밀\",\"channelType\":\"PRIVATE\"}").ok().id("$.data.channelId");
        post(creator, channels + "/" + channelId + "/members", "{\"accountIds\":[" + first.id() + "," + second.id() + "]}").ok();
        post(first, channels + "/" + channelId + "/accept-invitation").ok();
        post(second, channels + "/" + channelId + "/accept-invitation").ok();
        jdbc.update("UPDATE chat_channel_member SET joined_at = joined_at + interval '1 minute' WHERE channel_id = ? AND account_id = ?", channelId, second.id());

        post(creator, channels + "/" + channelId + "/leave").ok();

        assertThat(creatorOf(channelId)).isEqualTo(first.id());
        verify(realtime).toChannel(eq(channelId), eq("CHANNEL_UPDATED"),
                argThat(p -> p instanceof ChannelResponse r && first.id().equals(r.creatorAccountId())));
        // 넘겨받은 사람은 초대·내보내기를 할 수 있다.
        delete(first, channels + "/" + channelId + "/members/" + second.id()).ok();
    }

    @Test
    void 초대만_받은_사람은_승계_대상이_아니고_남은_참여자가_없으면_그대로_둔다() throws Exception {
        Member roomOwner = newMember("방장");
        Member creator = newMember("채널생성자");
        Member invited = newMember("초대만받음");
        Long roomId = newRoom(roomOwner, creator, invited);
        String channels = "/rooms/" + roomId + "/channels";
        Long channelId = post(creator, channels, "{\"name\":\"혼자\",\"channelType\":\"PRIVATE\"}").ok().id("$.data.channelId");
        post(creator, channels + "/" + channelId + "/members", "{\"accountIds\":[" + invited.id() + "]}").ok();

        post(creator, channels + "/" + channelId + "/leave").ok();

        assertThat(creatorOf(channelId)).isEqualTo(creator.id());
        verify(realtime, never()).toChannel(eq(channelId), eq("CHANNEL_UPDATED"), any());
    }

    @Test
    void 생성자가_아닌_사람이_나가면_생성자는_바뀌지_않는다() throws Exception {
        Member roomOwner = newMember("방장");
        Member creator = newMember("채널생성자");
        Member member = newMember("참여자");
        Long roomId = newRoom(roomOwner, creator, member);
        String channels = "/rooms/" + roomId + "/channels";
        Long channelId = post(creator, channels, "{\"name\":\"공개\",\"channelType\":\"PUBLIC\"}").ok().id("$.data.channelId");
        post(member, channels + "/" + channelId + "/join").ok();

        post(member, channels + "/" + channelId + "/leave").ok();

        assertThat(creatorOf(channelId)).isEqualTo(creator.id());
        verify(realtime, never()).toChannel(eq(channelId), eq("CHANNEL_UPDATED"), any());
    }

    @Test
    void 생성자가_방을_나가도_남은_참여자에게_넘어간다() throws Exception {
        Member roomOwner = newMember("방장");
        Member creator = newMember("채널생성자");
        Member member = newMember("남는사람");
        Long roomId = newRoom(roomOwner, creator, member);
        String channels = "/rooms/" + roomId + "/channels";
        Long channelId = post(creator, channels, "{\"name\":\"비밀\",\"channelType\":\"PRIVATE\"}").ok().id("$.data.channelId");
        post(creator, channels + "/" + channelId + "/members", "{\"accountIds\":[" + member.id() + "]}").ok();
        post(member, channels + "/" + channelId + "/accept-invitation").ok();

        delete(creator, "/rooms/" + roomId + "/members/me").ok();

        assertThat(creatorOf(channelId)).isEqualTo(member.id());
    }

    private Long creatorOf(Long channelId) {
        return jdbc.queryForObject("SELECT creator_account_id FROM chat_channel WHERE id = ?", Long.class, channelId);
    }
}
