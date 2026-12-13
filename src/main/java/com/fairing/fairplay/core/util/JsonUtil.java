package com.fairing.fairplay.core.util;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

public final class JsonUtil {

    // DB에 저장된 스냅샷 JSON과 형식을 맞추려고 Jackson 2 기본값(날짜를 타임스탬프 배열로 쓰기 등)을 유지한다.
    // Jackson 3는 java.time 지원이 databind에 들어 있어 JavaTimeModule 등록이 필요 없다.
    private static final ObjectMapper objectMapper = JsonMapper.builderWithJackson2Defaults().build();

    private JsonUtil() {
        // 유틸리티 클래스는 인스턴스화하지 않음
    }

    public static String toJson(Object obj) {
        if (obj == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JacksonException e) {
            throw new RuntimeException("Failed to serialize object to JSON", e);
        }
    }

    public static <T> T fromJson(String json, Class<T> clazz) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, clazz);
        } catch (JacksonException e) {
            throw new RuntimeException("Failed to deserialize JSON to object", e);
        }
    }
}
