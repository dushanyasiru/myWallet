package com.yasiru.wallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Sync logic against a fake Google: no network, no real credentials. */
class GoogleSheetsServiceTest {
    static final ObjectMapper MAPPER = new ObjectMapper();
    record Call(String method, String url, String body) {}

    KeyPair keys;
    String saJson;
    List<Call> calls;
    String existingTabs;   // JSON for the spreadsheet metadata reply
    int sheetsStatus;      // status for non-token calls

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        keys = g.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keys.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        saJson = MAPPER.writeValueAsString(Map.of("client_email", "wallet@proj.iam.gserviceaccount.com", "private_key", pem,
                "token_uri", "https://oauth2.example/token"));
        calls = new ArrayList<>();
        existingTabs = "{\"sheets\":[{\"properties\":{\"sheetId\":0,\"title\":\"My November\"}}]}";
        sheetsStatus = 200;
    }

    GoogleSheetsService service(String sheetId, String json) {
        return new GoogleSheetsService(sheetId, json, "", MAPPER, null, (method, url, headers, body) -> {
            calls.add(new Call(method, url, body));
            if (url.startsWith("https://oauth2.example")) return new GoogleSheetsService.Transport.Response(200, "{\"access_token\":\"tok\",\"expires_in\":3600}");
            if (sheetsStatus != 200) return new GoogleSheetsService.Transport.Response(sheetsStatus, "{\"error\":{\"message\":\"nope\"}}");
            assertThat(headers.get("Authorization")).isEqualTo("Bearer tok");
            if (method.equals("GET")) return new GoogleSheetsService.Transport.Response(200, existingTabs);
            if (url.endsWith(":batchUpdate")) return new GoogleSheetsService.Transport.Response(200, "{\"replies\":[{\"addSheet\":{\"properties\":{\"sheetId\":42}}}]}");
            return new GoogleSheetsService.Transport.Response(200, "{}");
        });
    }

    XlsxBuilder.Sheet sample() {
        XlsxBuilder.Sheet s = new XlsxBuilder.Sheet("December 2026", 28, 16);
        s.row(XlsxBuilder.title("December 2026"));
        s.row(XlsxBuilder.header("INCOME"), XlsxBuilder.header("Amount"));
        s.row(XlsxBuilder.text("Salary"), XlsxBuilder.money(new BigDecimal("259000")));
        s.row(XlsxBuilder.bold("Bal 1 (income - bills)"), XlsxBuilder.moneyBold(new BigDecimal("199000")));
        return s;
    }

    @Test
    void jwtIsSignedWithTheServiceAccountKey() throws Exception {
        String jwt = service("sheet1", saJson).jwtForTest(1_700_000_000L);
        String[] p = jwt.split("\\.");
        JsonNode claims = MAPPER.readTree(Base64.getUrlDecoder().decode(p[1]));
        assertThat(claims.get("iss").asText()).isEqualTo("wallet@proj.iam.gserviceaccount.com");
        assertThat(claims.get("scope").asText()).isEqualTo("https://www.googleapis.com/auth/spreadsheets");
        assertThat(claims.get("exp").asLong()).isEqualTo(1_700_003_600L);
        Signature v = Signature.getInstance("SHA256withRSA");
        v.initVerify(keys.getPublic());
        v.update((p[0] + "." + p[1]).getBytes(StandardCharsets.UTF_8));
        assertThat(v.verify(Base64.getUrlDecoder().decode(p[2]))).isTrue();
    }

    @Test
    void createsMissingTabThenWritesValuesAndFormatting() throws Exception {
        Map<String, XlsxBuilder.Sheet> tabs = new LinkedHashMap<>();
        tabs.put("Wallet 2026-12", sample());
        assertThat(service("sheet1", saJson).writeTabs(tabs)).containsExactly("Wallet 2026-12");

        List<String> kinds = calls.stream().map(c -> c.method() + " " + (c.url().contains("oauth2") ? "token" : c.url().contains(":batchUpdate") ? "batch" : c.url().contains("/values/") ? "values" : "meta")).toList();
        assertThat(kinds).containsExactly("POST token", "GET meta", "POST batch", "POST batch", "PUT values");
        assertThat(calls.get(2).body()).contains("addSheet").contains("Wallet 2026-12");       // tab created
        assertThat(calls.get(3).body()).contains("updateCells").contains("\"sheetId\":42")     // cleared + formatted
                .contains("#,##0.00").contains("\"bold\":true").contains("pixelSize");
        Call put = calls.get(4);
        assertThat(put.url()).contains("/sheet1/values/'Wallet%202026-12'!A1".replace("'", "%27").replace("!", "%21"));
        JsonNode body = MAPPER.readTree(put.body());
        assertThat(body.at("/values/2/0").asText()).isEqualTo("Salary");
        assertThat(body.at("/values/2/1").asDouble()).isEqualTo(259000.0);
        assertThat(body.at("/values/3/0").asText()).isEqualTo("Bal 1 (income - bills)");
    }

    @Test
    void existingWalletTabIsReusedNotDuplicated_andOtherTabsAreNeverTouched() throws Exception {
        existingTabs = "{\"sheets\":[{\"properties\":{\"sheetId\":0,\"title\":\"My November\"}},{\"properties\":{\"sheetId\":7,\"title\":\"wallet 2026-12\"}}]}";
        Map<String, XlsxBuilder.Sheet> tabs = new LinkedHashMap<>();
        tabs.put("Wallet 2026-12", sample());
        service("sheet1", saJson).writeTabs(tabs);
        assertThat(calls.stream().anyMatch(c -> c.body() != null && c.body().contains("addSheet"))).isFalse();
        assertThat(calls.stream().anyMatch(c -> c.body() != null && c.body().contains("\"sheetId\":7"))).isTrue();
        assertThat(calls.stream().anyMatch(c -> c.body() != null && c.body().contains("\"sheetId\":0"))).isFalse(); // "My November" untouched

        Map<String, XlsxBuilder.Sheet> foreign = new LinkedHashMap<>();
        foreign.put("My November", sample());
        assertThatThrownBy(() -> service("sheet1", saJson).writeTabs(foreign)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void notSharedGivesAHelpfulMessage() {
        sheetsStatus = 403;
        Map<String, XlsxBuilder.Sheet> tabs = Map.of("Wallet 2026-12", sample());
        assertThatThrownBy(() -> service("sheet1", saJson).writeTabs(tabs))
                .isInstanceOf(ApiException.class).hasMessageContaining("wallet@proj.iam.gserviceaccount.com").hasMessageContaining("Editor");
    }

    @Test
    void statusReportsWhatIsMissing_andAcceptsAFullSheetUrl() {
        assertThat(service("", "").status().configured()).isFalse();
        assertThat(service("", "").status().problem()).contains("GOOGLE_SA_JSON");
        assertThat(service("sheet1", "{not json").status().problem()).contains("not valid");
        assertThat(service("", saJson).status().problem()).contains("GOOGLE_SHEET_ID");
        GoogleSheetsService.Status ok = service("https://docs.google.com/spreadsheets/d/AbC-123_x/edit?usp=sharing", saJson).status();
        assertThat(ok.configured()).isTrue();
        assertThat(ok.sheetUrl()).isEqualTo("https://docs.google.com/spreadsheets/d/AbC-123_x");
        assertThat(ok.serviceAccountEmail()).isEqualTo("wallet@proj.iam.gserviceaccount.com");
    }
}
