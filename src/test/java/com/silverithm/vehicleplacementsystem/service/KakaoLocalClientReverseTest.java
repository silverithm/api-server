package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KakaoLocalClientReverseTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    @DisplayName("좌표→주소 — 도로명이 있으면 도로명, 없으면 지번, 둘 다 없으면 빈 글자")
    void mapReverse() throws Exception {
        assertThat(KakaoLocalClient.mapReverse(json.readTree("""
                {"documents":[{"road_address":{"address_name":"경남 진주시 동진로 155"},
                               "address":{"address_name":"경남 진주시 상대동 300"}}]}"""))).isEqualTo("경남 진주시 동진로 155");
        assertThat(KakaoLocalClient.mapReverse(json.readTree("""
                {"documents":[{"road_address":null,"address":{"address_name":"경남 진주시 상대동 300"}}]}""")))
                .isEqualTo("경남 진주시 상대동 300");
        assertThat(KakaoLocalClient.mapReverse(json.readTree("{\"documents\":[]}"))).isEmpty();
        assertThat(KakaoLocalClient.mapReverse(null)).isEmpty();
        assertThat(new KakaoLocalClient("").reverse(35.1, 128.1)).isEmpty(); // 키가 없으면 부르지 않는다
    }
}
