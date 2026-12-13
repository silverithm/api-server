package com.silverithm.vehicleplacementsystem.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 카카오 로컬 API — 주소 검색(address.json), 결과가 없으면 키워드 검색(keyword.json).
 * REST 키는 KAKAO_REST_API_KEY. 키가 없으면 {@link #ready()}가 false이고 찾기는 빈 결과를 낸다.
 * 찾는 글자는 어르신 댁 주소라서 로그에 남기지 않는다. 키도 로그에 남기지 않는다.
 */
@Slf4j
@Component
public class KakaoLocalClient {

    public record Place(String label, String address, double latitude, double longitude) {
    }

    private static final String BASE = "https://dapi.kakao.com/v2/local/search/";
    private static final int MAX_RESULTS = 5;

    private final String key;
    private final RestTemplate http;
    private final ObjectMapper json = new ObjectMapper();

    public KakaoLocalClient(@Value("${kakao.rest-api-key:}") String key) {
        this.key = key == null ? "" : key.trim();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(4000);
        factory.setReadTimeout(6000);
        this.http = new RestTemplate(factory);
    }

    public boolean ready() {
        return !key.isEmpty();
    }

    /** 찾을 글자 다듬기 — 공백을 하나로, 2~100자만. 아니면 null */
    public static String cleanQuery(String raw) {
        if (raw == null) {
            return null;
        }
        String q = raw.replaceAll("\\s+", " ").trim();
        return q.length() >= 2 && q.length() <= 100 ? q : null;
    }

    /** 후보 최대 5개. 키가 없거나 글자가 짧으면 빈 목록. 카카오가 실패하면 예외 */
    public List<Place> search(String raw) {
        String q = cleanQuery(raw);
        if (!ready() || q == null) {
            return List.of();
        }
        List<Place> out = mapAddress(call("address", q));
        return out.isEmpty() ? mapKeyword(call("keyword", q)) : out;
    }

    /** 주소 한 줄 → 좌표 하나. 못 찾거나 실패하면 비어 있다(예외를 던지지 않는다) */
    public Optional<Place> geocode(String address) {
        try {
            List<Place> found = search(address);
            return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
        } catch (RuntimeException e) {
            log.warn("[주소 좌표] 카카오 로컬 호출 실패: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /**
     * 좌표 → 주소 한 줄(도로명이 있으면 도로명, 없으면 지번). 못 찾으면 빈 문자열, 키가 없거나 호출이 실패하면 비어 있다.
     * 좌표는 어르신 댁이라 로그에 남기지 않는다.
     */
    public Optional<String> reverse(double latitude, double longitude) {
        if (!ready()) {
            return Optional.empty();
        }
        try {
            URI uri = UriComponentsBuilder.fromHttpUrl("https://dapi.kakao.com/v2/local/geo/coord2address.json")
                    .queryParam("x", longitude).queryParam("y", latitude)
                    .encode(StandardCharsets.UTF_8).build().toUri();
            return Optional.of(mapReverse(get(uri)));
        } catch (RuntimeException e) {
            log.warn("[좌표 주소] 카카오 로컬 호출 실패: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** coord2address 응답 → "경남 진주시 동진로 155" (도로명 없으면 지번), 없으면 "" */
    static String mapReverse(JsonNode root) {
        for (JsonNode d : docs(root)) {
            String road = text(d.path("road_address").path("address_name"));
            if (!road.isEmpty()) {
                return road;
            }
            String jibun = text(d.path("address").path("address_name"));
            if (!jibun.isEmpty()) {
                return jibun;
            }
        }
        return "";
    }

    private JsonNode get(URI uri) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "KakaoAK " + key);
        String body = http.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody();
        try {
            return body == null ? null : json.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException("kakao body");
        }
    }

    private JsonNode call(String kind, String q) {
        URI uri = UriComponentsBuilder.fromHttpUrl(BASE + kind + ".json")
                .queryParam("query", q).queryParam("size", MAX_RESULTS)
                .encode(StandardCharsets.UTF_8).build().toUri();
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "KakaoAK " + key);
        String body = http.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody();
        try {
            return body == null ? null : json.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException("kakao body");
        }
    }

    /** 도로명이 있으면 그것을 이름으로, 지번을 아래 줄로 */
    static List<Place> mapAddress(JsonNode root) {
        List<Place> out = new ArrayList<>();
        for (JsonNode d : docs(root)) {
            double[] c = coords(d);
            if (c == null) {
                continue;
            }
            String road = text(d.path("road_address").path("address_name"));
            String jibun = text(d.path("address").path("address_name"));
            if (jibun.isEmpty()) {
                jibun = text(d.path("address_name"));
            }
            String label = road.isEmpty() ? jibun : road;
            if (label.isEmpty()) {
                continue;
            }
            String below = !road.isEmpty() && !jibun.isEmpty() && !jibun.equals(road) ? jibun : "";
            out.add(new Place(label, below, c[0], c[1]));
            if (out.size() >= MAX_RESULTS) {
                break;
            }
        }
        return out;
    }

    /** 장소 이름이 이름, 도로명(없으면 지번)이 아래 줄 */
    static List<Place> mapKeyword(JsonNode root) {
        List<Place> out = new ArrayList<>();
        for (JsonNode d : docs(root)) {
            double[] c = coords(d);
            if (c == null) {
                continue;
            }
            String road = text(d.path("road_address_name"));
            String jibun = text(d.path("address_name"));
            String label = text(d.path("place_name"));
            if (label.isEmpty()) {
                label = road.isEmpty() ? jibun : road;
            }
            if (label.isEmpty()) {
                continue;
            }
            String addr = road.isEmpty() ? jibun : road;
            out.add(new Place(label, addr.equals(label) ? "" : addr, c[0], c[1]));
            if (out.size() >= MAX_RESULTS) {
                break;
            }
        }
        return out;
    }

    private static List<JsonNode> docs(JsonNode root) {
        List<JsonNode> out = new ArrayList<>();
        if (root != null && root.path("documents").isArray()) {
            root.path("documents").forEach(out::add);
        }
        return out;
    }

    /** {위도, 경도}. 우리나라 밖이거나 읽을 수 없으면 null (x=경도, y=위도 문자열) */
    private static double[] coords(JsonNode d) {
        try {
            double lng = Double.parseDouble(d.path("x").asText(""));
            double lat = Double.parseDouble(d.path("y").asText(""));
            if (lat < 32.5 || lat > 39.5 || lng < 123.5 || lng > 132.5) {
                return null;
            }
            return new double[]{lat, lng};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String text(JsonNode n) {
        return n == null || n.isMissingNode() || n.isNull() ? "" : n.asText("").trim();
    }
}
