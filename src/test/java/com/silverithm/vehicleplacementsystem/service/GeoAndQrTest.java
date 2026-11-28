package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.silverithm.vehicleplacementsystem.util.GeoDistance;
import com.silverithm.vehicleplacementsystem.util.QrSvg;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GeoAndQrTest {

    private static final double LAT = 35.1709043;
    private static final double LNG = 128.0820769;

    @Test
    @DisplayName("같은 점은 0m, 위도 0.001도는 약 111m")
    void haversine() {
        assertThat(GeoDistance.meters(LAT, LNG, LAT, LNG)).isZero();
        assertThat(GeoDistance.meters(LAT, LNG, LAT + 0.001, LNG)).isBetween(110, 112);
        // 서울-부산 약 325km
        assertThat(GeoDistance.meters(37.5665, 126.9780, 35.1796, 129.0756)).isBetween(320_000, 330_000);
    }

    @Test
    @DisplayName("QR SVG는 viewBox와 하나의 path, 여백이 있다")
    void svg() {
        String svg = QrSvg.render("https://carev.kr/attend?t=abc");
        assertThat(svg).startsWith("<svg").contains("viewBox=\"0 0 ").contains("<path d=\"M");
        assertThat(svg.split("<path", -1)).hasSize(2);
        // 여백 4칸 — 첫 칸은 4보다 안쪽에서 시작한다
        assertThat(svg).doesNotContain("M0 ").doesNotContain("M3 ");
    }

    @Test
    @DisplayName("QR 주소에서 토큰만 꺼낸다 — /attend 경로와 t 값이 있어야 한다")
    void tokenParsing() {
        assertThat(AttendanceQrService.tokenOf("https://carev.kr/attend?t=abcDEF_-123")).isEqualTo("abcDEF_-123");
        assertThat(AttendanceQrService.tokenOf("https://carev.kr/attend?x=1&t=zz")).isEqualTo("zz");
        assertThat(AttendanceQrService.tokenOf("https://carev.kr/other?t=zz")).isNull();
        assertThat(AttendanceQrService.tokenOf("https://carev.kr/attend")).isNull();
        assertThat(AttendanceQrService.tokenOf("not a url")).isNull();
        assertThat(AttendanceQrService.tokenOf(null)).isNull();
        assertThat(AttendanceQrService.newToken()).hasSize(32).matches("[A-Za-z0-9_-]+");
    }
}
