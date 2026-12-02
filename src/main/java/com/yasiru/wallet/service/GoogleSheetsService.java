package com.yasiru.wallet.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * One-way sync: writes each month into its own tab ("Wallet 2026-12") of a Google Sheet, using a service account.
 * Only tabs with the "Wallet " prefix are ever created, cleared or written, so the owner's own tabs are never touched.
 */
@Service
public class GoogleSheetsService {
    public static final String TAB_PREFIX = "Wallet ";
    private static final String SCOPE = "https://www.googleapis.com/auth/spreadsheets";
    private static final String API = "https://sheets.googleapis.com/v4/spreadsheets/";
    private static final Pattern URL_ID = Pattern.compile("/d/([a-zA-Z0-9_-]+)");

    /** HTTP seam so the sync logic can be tested without Google. */
    public interface Transport {
        Response send(String method, String url, Map<String, String> headers, String body) throws IOException;

        record Response(int status, String body) {}
    }

    public record Status(boolean configured, String sheetUrl, String serviceAccountEmail, String problem) {}

    private record Creds(String email, PrivateKey key, String tokenUri) {}

    private final String sheetId;
    private final String saJson;
    private final String saFile;
    private final ObjectMapper mapper;
    private final ExportService exports;
    private final Transport transport;
    private Creds creds;
    private String credsProblem;
    private boolean credsLoaded;
    private String token;
    private Instant tokenExpiry = Instant.EPOCH;

    @Autowired
    public GoogleSheetsService(@Value("${app.google.sheet-id:}") String sheetId,
                               @Value("${app.google.service-account-json:}") String saJson,
                               @Value("${app.google.service-account-file:}") String saFile,
                               ObjectMapper mapper, ExportService exports) {
        this(sheetId, saJson, saFile, mapper, exports, defaultTransport());
    }

    GoogleSheetsService(String sheetId, String saJson, String saFile, ObjectMapper mapper, ExportService exports, Transport transport) {
        this.sheetId = extractId(sheetId);
        this.saJson = saJson == null ? "" : saJson.trim();
        this.saFile = saFile == null ? "" : saFile.trim();
        this.mapper = mapper;
        this.exports = exports;
        this.transport = transport;
    }

    // ---------------------------------------------------------------- public API
    public synchronized Status status() {
        loadCreds();
        if (creds == null) return new Status(false, null, null, credsProblem);
        if (sheetId.isEmpty()) return new Status(false, null, creds.email(), "GOOGLE_SHEET_ID is not set");
        return new Status(true, "https://docs.google.com/spreadsheets/d/" + sheetId, creds.email(), null);
    }

    /** Writes the given months; returns the tab names. */
    public List<String> sync(List<YearMonth> months) {
        Map<String, XlsxBuilder.Sheet> tabs = new LinkedHashMap<>();
        for (YearMonth ym : months) tabs.put(TAB_PREFIX + ym, exports.monthSheet(ym));
        return writeTabs(tabs);
    }

    synchronized List<String> writeTabs(Map<String, XlsxBuilder.Sheet> tabs) {
        requireConfigured();
        String base = API + sheetId;
        JsonNode meta = call("GET", base + "?fields=sheets.properties(sheetId,title)", null);
        Map<String, Integer> ids = new HashMap<>();
        for (JsonNode s : meta.path("sheets")) ids.put(s.path("properties").path("title").asText().toLowerCase(), s.path("properties").path("sheetId").asInt());

        for (Map.Entry<String, XlsxBuilder.Sheet> e : tabs.entrySet()) {
            String tab = e.getKey();
            if (!tab.startsWith(TAB_PREFIX)) throw new IllegalArgumentException("Refusing to touch a tab outside the Wallet prefix: " + tab);
            Integer sid = ids.get(tab.toLowerCase());
            if (sid == null) {
                ObjectNode add = mapper.createObjectNode();
                add.putObject("addSheet").putObject("properties").put("title", tab);
                JsonNode r = call("POST", base + ":batchUpdate", mapper.createObjectNode().set("requests", mapper.createArrayNode().add(add)));
                sid = r.at("/replies/0/addSheet/properties/sheetId").asInt();
                ids.put(tab.toLowerCase(), sid);
            }
            call("POST", base + ":batchUpdate", mapper.createObjectNode().set("requests", formatRequests(sid, e.getValue())));
            String range = "'" + tab.replace("'", "''") + "'!A1";
            ObjectNode body = mapper.createObjectNode();
            body.put("range", range).put("majorDimension", "ROWS");
            body.set("values", values(e.getValue()));
            call("PUT", base + "/values/" + pathEncode(range) + "?valueInputOption=RAW", body);
        }
        return new ArrayList<>(tabs.keySet());
    }

    // ---------------------------------------------------------------- request building
    ArrayNode values(XlsxBuilder.Sheet sheet) {
        ArrayNode rows = mapper.createArrayNode();
        for (List<XlsxBuilder.Cell> row : sheet.rows) {
            ArrayNode r = rows.addArray();
            for (XlsxBuilder.Cell c : row) {
                if (c == null || c.value() == null) r.add("");
                else if (c.value() instanceof BigDecimal bd) r.add(bd.doubleValue());
                else if (c.value() instanceof Number n) r.add(n.doubleValue());
                else r.add(c.value().toString());
            }
        }
        return rows;
    }

    /** Clears the tab (values + formatting), sets column widths and cell styles. */
    ArrayNode formatRequests(int sid, XlsxBuilder.Sheet sheet) {
        ArrayNode reqs = mapper.createArrayNode();
        ObjectNode clear = reqs.addObject().putObject("updateCells");
        clear.putObject("range").put("sheetId", sid);
        clear.put("fields", "userEnteredValue,userEnteredFormat");

        for (int i = 0; i < sheet.widths.length; i++) {
            ObjectNode w = reqs.addObject().putObject("updateDimensionProperties");
            ObjectNode range = w.putObject("range");
            range.put("sheetId", sid).put("dimension", "COLUMNS").put("startIndex", i).put("endIndex", i + 1);
            w.putObject("properties").put("pixelSize", (int) Math.round(sheet.widths[i] * 7));
            w.put("fields", "pixelSize");
        }
        for (int r = 0; r < sheet.rows.size(); r++) {
            List<XlsxBuilder.Cell> row = sheet.rows.get(r);
            for (int c = 0; c < row.size(); c++) {
                XlsxBuilder.Cell cell = row.get(c);
                if (cell == null || cell.value() == null || cell.style() == XlsxBuilder.NORMAL) continue;
                ObjectNode rc = reqs.addObject().putObject("repeatCell");
                ObjectNode range = rc.putObject("range");
                range.put("sheetId", sid).put("startRowIndex", r).put("endRowIndex", r + 1).put("startColumnIndex", c).put("endColumnIndex", c + 1);
                ObjectNode fmt = rc.putObject("cell").putObject("userEnteredFormat");
                switch (cell.style()) {
                    case XlsxBuilder.HEADER -> { bg(fmt, 0.714, 0.843, 0.659); fmt.putObject("textFormat").put("bold", true); }
                    case XlsxBuilder.TITLE -> { bg(fmt, 1.0, 0.851, 0.4); fmt.putObject("textFormat").put("bold", true).put("fontSize", 14); }
                    case XlsxBuilder.BOLD -> fmt.putObject("textFormat").put("bold", true);
                    case XlsxBuilder.MONEY -> number(fmt);
                    case XlsxBuilder.MONEY_BOLD -> { number(fmt); fmt.putObject("textFormat").put("bold", true); }
                    default -> { }
                }
                rc.put("fields", "userEnteredFormat(textFormat,backgroundColor,numberFormat)");
            }
        }
        return reqs;
    }

    private static void bg(ObjectNode fmt, double r, double g, double b) {
        fmt.putObject("backgroundColor").put("red", r).put("green", g).put("blue", b);
    }

    private static void number(ObjectNode fmt) {
        fmt.putObject("numberFormat").put("type", "NUMBER").put("pattern", "#,##0.00");
    }

    // ---------------------------------------------------------------- HTTP + auth
    private JsonNode call(String method, String url, JsonNode body) {
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("Authorization", "Bearer " + accessToken());
            headers.put("Content-Type", "application/json");
            Transport.Response res = transport.send(method, url, headers, body == null ? null : mapper.writeValueAsString(body));
            if (res.status() >= 300) throw googleError(res);
            return res.body() == null || res.body().isBlank() ? mapper.createObjectNode() : mapper.readTree(res.body());
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Could not reach Google Sheets: " + e.getMessage());
        }
    }

    private ApiException googleError(Transport.Response res) {
        String msg = "";
        try {
            msg = mapper.readTree(res.body()).path("error").path("message").asText("");
        } catch (Exception ignored) {
            // body was not JSON
        }
        if (res.status() == 403) {
            return new ApiException(HttpStatus.BAD_GATEWAY, "Google refused access. Share the sheet with " + creds.email()
                    + " as an Editor, and make sure the Google Sheets API is enabled. " + msg);
        }
        if (res.status() == 404) return new ApiException(HttpStatus.BAD_GATEWAY, "Sheet not found. Check GOOGLE_SHEET_ID.");
        return new ApiException(HttpStatus.BAD_GATEWAY, "Google Sheets error (" + res.status() + "): " + msg);
    }

    private String accessToken() throws IOException {
        if (token != null && Instant.now().isBefore(tokenExpiry.minusSeconds(60))) return token;
        long now = Instant.now().getEpochSecond();
        String jwt;
        try {
            jwt = buildJwt(creds, now);
        } catch (GeneralSecurityException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The service account key could not be used to sign in");
        }
        String form = "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=" + jwt;
        Transport.Response res = transport.send("POST", creds.tokenUri(), Map.of("Content-Type", "application/x-www-form-urlencoded"), form);
        if (res.status() != 200) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Could not sign in to Google (" + res.status() + "). Check the service account key.");
        }
        JsonNode j = mapper.readTree(res.body());
        token = j.path("access_token").asText();
        tokenExpiry = Instant.now().plusSeconds(j.path("expires_in").asLong(3600));
        return token;
    }

    private String buildJwt(Creds c, long now) throws GeneralSecurityException, IOException {
        ObjectNode header = mapper.createObjectNode().put("alg", "RS256").put("typ", "JWT");
        ObjectNode claims = mapper.createObjectNode().put("iss", c.email()).put("scope", SCOPE).put("aud", c.tokenUri())
                .put("iat", now).put("exp", now + 3600);
        String input = b64(mapper.writeValueAsBytes(header)) + "." + b64(mapper.writeValueAsBytes(claims));
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(c.key());
        sig.update(input.getBytes(StandardCharsets.UTF_8));
        return input + "." + b64(sig.sign());
    }

    /** Test hook. */
    String jwtForTest(long now) throws Exception {
        loadCreds();
        return buildJwt(creds, now);
    }

    private static String b64(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    // ---------------------------------------------------------------- config
    private void requireConfigured() {
        Status s = status();
        if (!s.configured()) {
            throw ApiException.badRequest("Google Sheet sync is not set up: " + (s.problem() == null ? "missing settings" : s.problem()));
        }
    }

    private void loadCreds() {
        if (credsLoaded) return;
        credsLoaded = true;
        String json = saJson;
        try {
            if (json.isEmpty() && !saFile.isEmpty()) json = Files.readString(Path.of(saFile));
        } catch (IOException e) {
            credsProblem = "Cannot read the service account file";
            return;
        }
        if (json.isEmpty()) {
            credsProblem = "GOOGLE_SA_JSON (or GOOGLE_SA_FILE) is not set";
            return;
        }
        try {
            JsonNode j = mapper.readTree(json);
            String email = j.path("client_email").asText("");
            String pem = j.path("private_key").asText("").replace("\\n", "\n");
            if (email.isEmpty() || pem.isEmpty()) {
                credsProblem = "The service account JSON has no client_email / private_key";
                return;
            }
            String b = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "").replaceAll("\\s", "");
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(b)));
            creds = new Creds(email, key, j.path("token_uri").asText("https://oauth2.googleapis.com/token"));
        } catch (Exception e) {
            credsProblem = "The service account JSON is not valid";
        }
    }

    static String extractId(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        Matcher m = URL_ID.matcher(s);
        return m.find() ? m.group(1) : s;
    }

    private static String pathEncode(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static Transport defaultTransport() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        return (method, url, headers, body) -> {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
            headers.forEach(b::header);
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            try {
                HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
                return new Transport.Response(r.statusCode(), r.body());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted", e);
            }
        };
    }
}
