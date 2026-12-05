package com.fiveoutoffive.moa_backend.integration.application.service;

import com.fiveoutoffive.moa_backend.integration.application.result.NotionDatabaseResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** 노션 공개 API 호출. 권한 만료(401)는 NotionAuthExpiredException 으로 구분한다. */
@Slf4j
@Component
public class NotionClient {

    private static final String API = "https://api.notion.com/v1";
    private static final String VERSION = "2022-06-28";
    private static final int MAX_CHILDREN = 100;

    private final RestClient restClient = RestClient.create();

    public tools.jackson.databind.JsonNode exchangeCode(String code, String clientId, String clientSecret, String redirectUri) {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
        return restClient.post().uri(API + "/oauth/token").header(HttpHeaders.AUTHORIZATION, "Basic " + basic).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("grant_type", "authorization_code", "code", code, "redirect_uri", redirectUri)).retrieve().body(tools.jackson.databind.JsonNode.class);
    }

    public List<NotionDatabaseResponse> searchDatabases(String token) {
        tools.jackson.databind.JsonNode body = authed(token).post().uri(API + "/search").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("filter", Map.of("value", "database", "property", "object"))).retrieve().body(tools.jackson.databind.JsonNode.class);
        List<NotionDatabaseResponse> result = new ArrayList<>();
        body.path("results").forEach(node -> result.add(toDatabase(node)));
        return result;
    }

    public NotionDatabaseResponse retrieveDatabase(String token, String databaseId) {
        return toDatabase(authed(token).get().uri(API + "/databases/{id}", databaseId).retrieve().body(tools.jackson.databind.JsonNode.class));
    }

    public String createPage(String token, String databaseId, String title, List<Map<String, Object>> blocks) {
        List<List<Map<String, Object>>> chunks = chunks(blocks);
        String pageId = authed(token).post().uri(API + "/pages").contentType(MediaType.APPLICATION_JSON).body(Map.of(
                "parent", Map.of("database_id", databaseId),
                "properties", titleProperty(title),
                "children", chunks.isEmpty() ? List.of() : chunks.getFirst())).retrieve().body(tools.jackson.databind.JsonNode.class).path("id").asString("");
        chunks.stream().skip(1).forEach(chunk -> append(token, pageId, chunk));
        return pageId;
    }

    /**
     * 페이지 제목과 본문을 새 내용으로 바꾼다. 같은 회차를 다시 내보내면 덧붙이지 않고 갱신해야 해서다(요구사항 72).
     * 새 블록을 먼저 붙이고 옛 블록을 지운다. 중간에 실패해도 빈 페이지가 남지 않고, 다음 내보내기가 남은 블록까지 정리한다.
     */
    public void replacePage(String token, String pageId, String title, List<Map<String, Object>> blocks) {
        authed(token).patch().uri(API + "/pages/{id}", pageId).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("properties", titleProperty(title))).retrieve().toBodilessEntity();
        List<String> oldBlockIds = childBlockIds(token, pageId);
        chunks(blocks).forEach(chunk -> append(token, pageId, chunk));
        oldBlockIds.forEach(id -> authed(token).delete().uri(API + "/blocks/{id}", id).retrieve().toBodilessEntity());
    }

    /** 사용자가 노션에서 페이지를 지웠다(휴지통 포함). 이때는 갱신 대신 새 페이지를 만든다. */
    public static boolean isPageGone(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        return status == 404 || status == 400 && e.getResponseBodyAsString().contains("archived");
    }

    private void append(String token, String pageId, List<Map<String, Object>> children) {
        authed(token).patch().uri(API + "/blocks/{id}/children", pageId).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("children", children)).retrieve().toBodilessEntity();
    }

    private List<String> childBlockIds(String token, String pageId) {
        List<String> ids = new ArrayList<>();
        String cursor = null;
        do {
            String startCursor = cursor;
            tools.jackson.databind.JsonNode body = authed(token).get().uri(API + "/blocks/{id}/children", builder -> {
                builder.queryParam("page_size", MAX_CHILDREN);
                if (startCursor != null) {
                    builder.queryParam("start_cursor", startCursor);
                }
                return builder.build(pageId);
            }).retrieve().body(tools.jackson.databind.JsonNode.class);
            body.path("results").forEach(node -> ids.add(node.path("id").asString("")));
            cursor = body.path("has_more").asBoolean(false) ? body.path("next_cursor").asString(null) : null;
        } while (cursor != null);
        return ids;
    }

    /** 노션은 한 요청에 자식 블록을 100개까지만 받는다. */
    private static List<List<Map<String, Object>>> chunks(List<Map<String, Object>> blocks) {
        List<List<Map<String, Object>>> chunks = new ArrayList<>();
        for (int i = 0; i < blocks.size(); i += MAX_CHILDREN) {
            chunks.add(blocks.subList(i, Math.min(i + MAX_CHILDREN, blocks.size())));
        }
        return chunks;
    }

    private static Map<String, Object> titleProperty(String title) {
        return Map.of("title", Map.of("title", NotionPageBuilder.text(title)));
    }

    private RestClient authed(String token) {
        return restClient.mutate().defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token).defaultHeader("Notion-Version", VERSION).build();
    }

    /** 목록과 단건 조회가 같은 이름을 주도록 함께 쓴다. 서식이 섞인 제목은 여러 조각으로 오므로 이어 붙인다. */
    private NotionDatabaseResponse toDatabase(tools.jackson.databind.JsonNode node) {
        StringBuilder title = new StringBuilder();
        node.path("title").forEach(part -> title.append(part.path("plain_text").asString("")));
        return new NotionDatabaseResponse(node.path("id").asString(""), title.toString());
    }

}
