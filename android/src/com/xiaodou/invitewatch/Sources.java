package com.xiaodou.invitewatch;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 小豆邀请码 · 公开网络聚合核心（纯 Java，无 Android 依赖）。
 * 只读取公开可访问的网页 / JSON，不登录 App、不逆向私有接口。
 */
public final class Sources {

    public static final String INVITE_PREFIX = "https://activity.doubao.com/ug/invite-share/M-";
    private static final String USER_AGENT =
            "XiaodouInviteWatch/1.0 (Android; personal, non-commercial; only public pages/APIs)";
    private static final long CN_OFFSET_MS = 8L * 3600L * 1000L;
    private static final int MAX_BYTES = 3_000_000;

    private static final Set<String> PLACEHOLDER_CODES = new HashSet<>(Arrays.asList(
            "000000", "111111", "123456", "654321", "ABCDEF", "XXXXXX",
            "AAAAAA", "FFFFFF", "CODE00", "TEST00", "XXX000"
    ));
    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "INVITE", "DOUBAO", "XIAODOU", "ACTIVITY", "PYTHON", "GITHUB",
            "GITHUBIO", "SEARCH", "WEBSIT", "BROWSE", "CANCEL", "SUBMIT",
            "FOLLOW", "RETURN", "STATUS", "UPDATE", "BUTTON", "PUBLIC",
            "ONLINE", "SYSTEM", "MANUAL", "PLEASE", "FRIEND"
    ));

    private static final Pattern OFFICIAL_CODE_RE =
            Pattern.compile("/INVITE-SHARE/M-([A-Z0-9]{6})(?![A-Z0-9])");
    private static final Pattern BARE_CODE_RE =
            Pattern.compile("(?:M-)?([A-Z0-9]{6})");
    private static final Pattern DATE_RE = Pattern.compile(
            "(20\\d{2})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?" +
                    "(?:[ T]+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?:\\.\\d+)?)?" +
                    "(?:\\s*(Z|[+-]\\d{2}:?\\d{2}))?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MD_RE = Pattern.compile(
            "(?<!\\d)(\\d{1,2})[-/.](\\d{1,2})(?:\\s+(\\d{1,2}):(\\d{2}))?");
    private static final Pattern EXPIRY_RE = Pattern.compile(
            "(?:有效期至|有效期到|过期时间|过期至|失效时间|expires?(?:\\s+at)?)" +
                    "\\s*[：:]?\\s*" +
                    "(20\\d{2}[-/.年]\\d{1,2}[-/.月]\\d{1,2}日?" +
                    "(?:\\s*\\d{1,2}:\\d{2}(?::\\d{2})?)?)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INVITE_TEXT_RE = Pattern.compile(
            "(?:邀请码|邀請碼|invite\\s*code)\\s*[：:\\s]\\s*([A-Za-z0-9]{6})(?![A-Za-z0-9])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DATA_CODE_RE = Pattern.compile(
            "data-code=[\"']([A-Za-z0-9]{6})[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern OFFICIAL_URL_RE = Pattern.compile(
            "activity\\.doubao\\.com/ug/invite-share/M-([A-Za-z0-9]{6})",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_DATE_META_RE = Pattern.compile(
            "property=[\"']article:published_time[\"']\\s+content=[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_DATE_META_REV_RE = Pattern.compile(
            "content=[\"']([^\"']+)[\"']\\s+property=[\"']article:published_time[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_TIME_RE = Pattern.compile(
            "<time[^>]+datetime=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern ENTITY_RE = Pattern.compile(
            "&(#x?[0-9a-fA-F]+|[a-zA-Z]+);");
    private static final Pattern USED_RE = Pattern.compile("(?<!un)used", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHITESPACE_RE = Pattern.compile("\\s+");

    private Sources() {}

    // ------------------------------------------------------------------
    // 数据模型
    // ------------------------------------------------------------------

    public static final class Obs {
        public String code = "";
        public String source = "";
        public String platform = "";
        public String sourceUrl = "";
        public long foundAt = 0L;       // 毫秒时间戳，0 表示未知
        public long expiresAt = 0L;
        public String status = "unknown";
        public String snippet = "";
        public String expiryNote = "";
        public int score = 0;

        public String officialUrl() {
            return INVITE_PREFIX + code;
        }

        public String statusLabel() {
            switch (status == null ? "" : status) {
                case "likely_available":
                case "available":
                case "unused":
                    return "可能可用";
                case "used":
                    return "已使用";
                case "likely_expired":
                    return "可能已过期";
                case "expired":
                    return "已过期";
                default:
                    return "待确认";
            }
        }

        public boolean isUsableCandidate() {
            return !("used".equals(status) || "expired".equals(status) || "likely_expired".equals(status));
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("code", code);
                o.put("source", source);
                o.put("platform", platform);
                o.put("sourceUrl", sourceUrl);
                o.put("foundAt", foundAt);
                o.put("expiresAt", expiresAt);
                o.put("status", status);
                o.put("snippet", snippet);
                o.put("expiryNote", expiryNote);
                o.put("score", score);
            } catch (Exception ignored) {
            }
            return o;
        }

        public static Obs fromJson(JSONObject o) {
            Obs x = new Obs();
            x.code = o.optString("code", "");
            x.source = o.optString("source", "");
            x.platform = o.optString("platform", "");
            x.sourceUrl = o.optString("sourceUrl", "");
            x.foundAt = o.optLong("foundAt", 0L);
            x.expiresAt = o.optLong("expiresAt", 0L);
            x.status = o.optString("status", "unknown");
            x.snippet = o.optString("snippet", "");
            x.expiryNote = o.optString("expiryNote", "");
            x.score = o.optInt("score", 0);
            return x;
        }
    }

    public static final class FetchResult {
        public List<Obs> codes = new ArrayList<>();
        public int okSources = 0;
        public int totalSources = 0;
        public final List<String> errors = new ArrayList<>();
        public long fetchedAt = System.currentTimeMillis();
        public boolean fromCache = false;
    }

    private static final class HttpResult {
        final String text;
        final String finalUrl;

        HttpResult(String text, String finalUrl) {
            this.text = text;
            this.finalUrl = finalUrl;
        }
    }

    private interface Fetcher {
        List<Obs> fetch() throws Exception;
    }

    private static final class SourceDef {
        final String id;
        final String name;
        final Fetcher fetcher;

        SourceDef(String id, String name, Fetcher fetcher) {
            this.id = id;
            this.name = name;
            this.fetcher = fetcher;
        }
    }

    private static final class RawEntry {
        String code;
        String context;
        long foundAt;
        long expiresAt;
        String status;
    }

    private static List<SourceDef> buildSources() {
        List<SourceDef> defs = new ArrayList<>();
        defs.add(new SourceDef("xiaodouzhinan", "小豆指南", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception { return sourceXiaodouzhinan(); }
        }));
        defs.add(new SourceDef("liupeng", "互助码池", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception { return sourceLiupeng(); }
        }));
        defs.add(new SourceDef("good1uck", "GitHub · X 聚合", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception { return sourceGood1uck(); }
        }));
        defs.add(new SourceDef("tranger", "GitHub · 论坛/小红书聚合", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception { return sourceTranger(); }
        }));
        defs.add(new SourceDef("grok", "Grok 聚合站", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception {
                return sourceGeneric("Grok 聚合站", "https://xiaodou-codes.grok.me/",
                        "X / 微博 / 小红书 / 抖音 / 知乎");
            }
        }));
        defs.add(new SourceDef("onehack", "OneHack 论坛", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception {
                return sourceGeneric("OneHack 论坛",
                        "https://onehack.st/t/free-xiaodou-codes-9-600-credits-an-ai-that-calls-and-reminds/327494",
                        "论坛");
            }
        }));
        defs.add(new SourceDef("abm365", "帮盲社区", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception {
                return sourceGeneric("帮盲社区", "http://bbs.abm365.cn/m/post/58079", "论坛");
            }
        }));
        defs.add(new SourceDef("binmt", "MT论坛", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception {
                return sourceGeneric("MT论坛", "https://bbs.binmt.cc/thread-177486-1-1.html", "论坛");
            }
        }));
        defs.add(new SourceDef("nodeloc", "NodeLoc 论坛", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception {
                return sourceGeneric("NodeLoc 论坛", "https://www.nodeloc.com/t/120231", "论坛");
            }
        }));
        defs.add(new SourceDef("watcha", "观猹社区", new Fetcher() {
            @Override public List<Obs> fetch() throws Exception {
                return sourceGeneric("观猹社区", "https://watcha.cn/discuss/topics/33", "论坛");
            }
        }));
        return defs;
    }

    // ------------------------------------------------------------------
    // 抓取入口
    // ------------------------------------------------------------------

    public static FetchResult fetchAll() {
        final long now = System.currentTimeMillis();
        final List<SourceDef> defs = buildSources();
        FetchResult result = new FetchResult();
        result.fetchedAt = now;
        result.totalSources = defs.size();

        ExecutorService pool = Executors.newFixedThreadPool(6, new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "xiaodou-fetch");
                t.setDaemon(true);
                return t;
            }
        });

        List<Future<List<Obs>>> futures = new ArrayList<>();
        for (final SourceDef def : defs) {
            futures.add(pool.submit(() -> def.fetcher.fetch()));
        }

        List<Obs> all = new ArrayList<>();
        for (int i = 0; i < defs.size(); i++) {
            SourceDef def = defs.get(i);
            try {
                List<Obs> part = futures.get(i).get(24, TimeUnit.SECONDS);
                if (part != null) {
                    all.addAll(part);
                    result.okSources++;
                } else {
                    result.okSources++;
                }
            } catch (Exception e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                result.errors.add(def.name + "：" + shortError(cause));
            }
        }
        pool.shutdownNow();

        Map<String, Obs> merged = new HashMap<>();
        for (Obs obs : all) {
            if (obs == null || obs.code == null || obs.code.isEmpty()) continue;
            Obs old = merged.get(obs.code);
            if (old == null || better(obs, old)) {
                merged.put(obs.code, obs);
            }
        }

        List<Obs> list = new ArrayList<>(merged.values());
        Collections.sort(list, (a, b) -> {
            if (a.score != b.score) return Integer.compare(b.score, a.score);
            if (a.foundAt != b.foundAt) return Long.compare(b.foundAt, a.foundAt);
            return a.code.compareTo(b.code);
        });
        result.codes = list;
        return result;
    }

    private static boolean better(Obs a, Obs b) {
        if (a.score != b.score) return a.score > b.score;
        if (a.foundAt != b.foundAt) return a.foundAt > b.foundAt;
        return statusRank(a.status) > statusRank(b.status);
    }

    private static int statusRank(String status) {
        if ("likely_available".equals(status) || "available".equals(status) || "unused".equals(status)) return 3;
        if ("unknown".equals(status) || status == null) return 2;
        if ("likely_expired".equals(status)) return 1;
        return 0;
    }

    private static String shortError(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
        msg = msg.replace('\n', ' ').trim();
        return msg.length() > 70 ? msg.substring(0, 70) + "…" : msg;
    }

    // ------------------------------------------------------------------
    // 各公开数据源
    // ------------------------------------------------------------------

    private static List<Obs> sourceXiaodouzhinan() throws Exception {
        HttpResult r = httpGet("https://www.xiaodouzhinan.com/api/codes", "application/json", 12);
        JSONObject root = new JSONObject(r.text);
        long updated = parseDateTime(root.opt("updated_at"));
        List<Obs> out = new ArrayList<>();
        JSONArray arr = root.optJSONArray("codes");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            String code = normalizeCode(item.opt("code"));
            if (code == null) continue;
            long found = parseDateTime(item.opt("found_at"));
            if (found == 0L) found = updated;
            long exp = parseDateTime(item.opt("expires_at"));
            String status = item.optBoolean("likely_expired", false) ? "likely_expired" : "likely_available";
            String snippet = "小豆指南公开码池 · 赞 " + item.optInt("up", 0) + " / 踩 " + item.optInt("down", 0);
            Obs obs = finalizeObservation(code, "小豆指南", "小豆指南码池", r.finalUrl,
                    found, exp, status, snippet);
            if (obs != null) out.add(obs);
        }
        return out;
    }

    private static List<Obs> sourceLiupeng() throws Exception {
        HttpResult r = httpGet("https://xiaodou.liupeng.work/api/codes?page=1", "application/json", 12);
        JSONObject root = new JSONObject(r.text);
        int unused = root.optInt("unused", 0);
        List<Obs> out = new ArrayList<>();
        JSONArray arr = root.optJSONArray("items");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            String code = normalizeCode(item.opt("code"));
            if (code == null) continue;
            long found = parseDateTime(item.opt("added_at"));
            long exp = parseDateTime(item.opt("expires_at"));
            String raw = item.optString("status", "未知");
            String rawStatus = raw.toLowerCase(Locale.ROOT);
            String status = (rawStatus.contains("used") || rawStatus.contains("已使用")) ? "used" : "likely_available";
            String snippet = "互助码池 · 状态：" + raw + " · 当前未使用 " + unused + " 个";
            Obs obs = finalizeObservation(code, "互助码池", "互助分享站", r.finalUrl,
                    found, exp, status, snippet);
            if (obs != null) out.add(obs);
        }
        return out;
    }

    private static List<Obs> sourceGood1uck() throws Exception {
        String url = "https://good1uck.github.io/xiaodou-codes/codes.json?ts=" + (System.currentTimeMillis() / 1000L);
        HttpResult r = httpGet(url, "application/json", 12);
        JSONObject root = new JSONObject(r.text);
        List<Obs> out = new ArrayList<>();
        JSONArray arr = root.optJSONArray("codes");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            String code = normalizeCode(item.opt("code"));
            if (code == null) continue;
            String official = item.optString("officialUrl", "");
            String note = item.optString("note", "");
            if (official.isEmpty() && !note.contains("invite-share") && !note.contains("邀请码")) {
                continue;
            }
            Object posted = item.opt("postedAtUtc");
            if (posted == null || posted == JSONObject.NULL) posted = item.opt("postedAt");
            long found = parseDateTime(posted);
            long exp = parseDateTime(item.opt("expires"));
            String rawStatus = item.optString("status", "");
            String status = statusFromText(rawStatus);
            String author = item.optString("author", "");
            String snippet = cleanText((author + "：" + note).replaceAll("^：", ""));
            String sourceUrl = item.optString("postUrl", "");
            if (sourceUrl.isEmpty()) sourceUrl = r.finalUrl;
            Obs obs = finalizeObservation(code, "GitHub · X 聚合", "X / 社交平台", sourceUrl,
                    found, exp, status, snippet);
            if (obs != null) out.add(obs);
        }
        return out;
    }

    private static List<Obs> sourceTranger() throws Exception {
        String url = "https://raw.githubusercontent.com/tranger1234/xiaodou-invite-codes/main/data.json?ts="
                + (System.currentTimeMillis() / 1000L);
        HttpResult r = httpGet(url, "application/json", 12);
        JSONObject root = new JSONObject(r.text);
        List<Obs> out = new ArrayList<>();
        JSONArray arr = root.optJSONArray("codes");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            String code = normalizeCode(item.opt("code"));
            if (code == null) continue;
            long found = parseDateTime(item.opt("foundAt"));
            String snippet = item.optString("snippet", "");
            long exp = extractExpiry(snippet);
            String platform = item.optString("platform", "论坛");
            String sourceName = item.optString("sourceName", "GitHub 聚合");
            String sourceUrl = item.optString("sourceUrl", "");
            String combined = (sourceName + "：" + snippet);
            if (combined.length() > 220) combined = combined.substring(0, 220);
            Obs obs = finalizeObservation(code, "GitHub · 论坛/小红书聚合", platform, sourceUrl,
                    found, exp, statusFromText(snippet), combined);
            if (obs != null) out.add(obs);
        }
        return out;
    }

    private static List<Obs> sourceGeneric(String name, String url, String platformHint) throws Exception {
        HttpResult r = httpGet(url, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", 12);
        return parseGenericPage(r.text, r.finalUrl, name, platformHint);
    }

    private static List<Obs> parseGenericPage(String rawHtml, String pageUrl, String source, String platformHint) {
        String raw = rawHtml == null ? "" : rawHtml;
        String text = htmlToText(raw);
        long pageDt = extractPageDate(raw, text);
        Map<String, RawEntry> collected = new LinkedHashMap<>();

        // 1) data-code 卡片
        Matcher dm = DATA_CODE_RE.matcher(raw);
        while (dm.find()) {
            int start = Math.max(0, dm.start() - 120);
            int end = Math.min(raw.length(), dm.end() + 900);
            String ctx = htmlToText(raw.substring(start, end));
            long dt = extractDateNear(ctx);
            if (dt == 0L) dt = pageDt;
            addRaw(collected, dm.group(1), ctx, dt);
        }

        // 2) 官方邀请链接
        Matcher om = OFFICIAL_URL_RE.matcher(raw);
        while (om.find()) {
            int start = Math.max(0, om.start() - 280);
            int end = Math.min(raw.length(), om.end() + 320);
            String ctx = htmlToText(raw.substring(start, end));
            long dt = extractDateNear(ctx);
            if (dt == 0L) dt = pageDt;
            addRaw(collected, om.group(1), ctx, dt);
        }

        // 3) “邀请码：XXXXXX”
        Matcher im = INVITE_TEXT_RE.matcher(text);
        while (im.find()) {
            int start = Math.max(0, im.start() - 100);
            int end = Math.min(text.length(), im.end() + 170);
            String ctx = text.substring(start, end);
            long dt = extractDateNear(ctx);
            if (dt == 0L) dt = pageDt;
            addRaw(collected, im.group(1), ctx, dt);
        }

        List<Obs> out = new ArrayList<>();
        for (RawEntry e : collected.values()) {
            Obs obs = finalizeObservation(e.code, source, platformHint, pageUrl,
                    e.foundAt, e.expiresAt, e.status, e.context);
            if (obs != null) out.add(obs);
        }
        return out;
    }

    private static void addRaw(Map<String, RawEntry> collected, String rawCode, String context, long dt) {
        String code = normalizeCode(rawCode);
        if (code == null) return;
        String ctx = cleanText(context);
        if (ctx.length() > 240) ctx = ctx.substring(0, 240);
        long exp = extractExpiry(ctx);
        String status = statusFromText(ctx);
        long found = dt != 0L ? dt : extractDateNear(ctx);
        RawEntry prev = collected.get(code);
        if (prev == null || ctx.length() > prev.context.length() || (exp != 0L && prev.expiresAt == 0L)) {
            RawEntry e = new RawEntry();
            e.code = code;
            e.context = ctx;
            e.foundAt = found;
            e.expiresAt = exp;
            e.status = status;
            collected.put(code, e);
        }
    }

    // ------------------------------------------------------------------
    // 规范化 / 状态 / 评分
    // ------------------------------------------------------------------

    public static String normalizeCode(Object raw) {
        if (raw == null || raw == JSONObject.NULL) return null;
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) return null;
        s = decodeEntities(s).toUpperCase(Locale.ROOT);
        String candidate;
        Matcher m = OFFICIAL_CODE_RE.matcher(s);
        if (m.find()) {
            candidate = m.group(1);
        } else {
            Matcher b = BARE_CODE_RE.matcher(s);
            if (!b.matches()) return null;
            candidate = b.group(1);
        }
        if (PLACEHOLDER_CODES.contains(candidate) || STOP_WORDS.contains(candidate)) return null;
        boolean allSame = true;
        for (int i = 1; i < candidate.length(); i++) {
            if (candidate.charAt(i) != candidate.charAt(0)) {
                allSame = false;
                break;
            }
        }
        if (allSame) return null;
        return candidate;
    }

    public static String statusFromText(String text) {
        String t = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (t.contains("未过期") || t.contains("not expired")) return "likely_available";
        if (t.contains("已过期") || t.contains("已失效") || t.contains("过期了")
                || t.contains("likely_expired") || t.contains("expired")) {
            return "likely_expired";
        }
        if (t.contains("未使用") || t.contains("可能可用") || t.contains("unused")
                || t.contains("maybe_available") || t.contains("available") || t.contains("可用")) {
            return "likely_available";
        }
        if (t.contains("已使用") || t.contains("用完了") || t.contains("已被使用")
                || t.contains("confirmed_used") || USED_RE.matcher(t).find()) {
            return "used";
        }
        return "unknown";
    }

    private static Obs finalizeObservation(String rawCode, String source, String platform, String sourceUrl,
                                           long foundAt, long expiresAt, String status, String snippet) {
        String code = normalizeCode(rawCode);
        if (code == null) return null;
        long now = System.currentTimeMillis();
        String expiryNote = "";
        long exp = expiresAt;
        if (exp > 0L && foundAt > 0L && (exp - foundAt) > 7L * 86400000L) {
            exp = 0L;
            expiryNote = "以 App 内为准";
        } else if (exp > 0L && foundAt == 0L && (exp - now) > 120L * 86400000L) {
            exp = 0L;
            expiryNote = "以 App 内为准";
        }
        if (exp > 0L && exp <= now) {
            status = "expired";
            expiryNote = "已过期";
        }
        if ("likely_expired".equals(status) && exp == 0L) {
            expiryNote = "可能已过期";
        }
        if (status == null || status.isEmpty()) status = "unknown";
        int score = computeScore(foundAt, exp, status, source, now);

        Obs obs = new Obs();
        obs.code = code;
        obs.source = source == null ? "" : source;
        obs.platform = platform == null ? "" : platform;
        obs.sourceUrl = sourceUrl == null ? "" : sourceUrl;
        obs.foundAt = foundAt;
        obs.expiresAt = exp;
        obs.status = status;
        obs.snippet = snippet == null ? "" : cleanText(snippet);
        if (obs.snippet.length() > 220) obs.snippet = obs.snippet.substring(0, 220);
        obs.expiryNote = expiryNote;
        obs.score = score;
        return obs;
    }

    private static int computeScore(long foundAt, long expiresAt, String status, String source, long now) {
        double score = 40.0;
        if ("likely_available".equals(status) || "available".equals(status) || "unused".equals(status)) {
            score += 18;
        } else if ("used".equals(status)) {
            score -= 40;
        } else if ("likely_expired".equals(status) || "expired".equals(status)) {
            score -= 55;
        }
        if (foundAt > 0L) {
            double ageH = Math.max(0.0, (now - foundAt) / 3600000.0);
            if (ageH <= 1) score += 30;
            else if (ageH <= 3) score += 24;
            else if (ageH <= 6) score += 18;
            else if (ageH <= 24) score += 10;
            else if (ageH <= 48) score += 2;
            else if (ageH <= 72) score -= 10;
            else score -= 28;
        } else {
            score -= 12;
        }
        if ("小豆指南".equals(source) || "互助码池".equals(source)) score += 8;
        if (expiresAt > now && expiresAt <= now + 7L * 86400000L) score += 4;

        int s = (int) Math.round(Math.max(0.0, Math.min(100.0, score)));
        if ("used".equals(status)) s = Math.min(s, 28);
        if ("likely_expired".equals(status) || "expired".equals(status)) s = Math.min(s, 18);
        return s;
    }

    // ------------------------------------------------------------------
    // 时间解析
    // ------------------------------------------------------------------

    public static long parseDateTime(Object value) {
        if (value == null || value == JSONObject.NULL) return 0L;
        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            if (d <= 0) return 0L;
            long ts = d > 1e12 ? (long) d : (long) (d * 1000.0);
            return ts;
        }
        String s = String.valueOf(value).trim();
        if (s.isEmpty()) return 0L;
        s = s.replace("北京时间", "").replace("UTC", "").trim();
        s = s.replace("年", "-").replace("月", "-").replace("日", " ").trim();
        long dt = parseDateMatch(s);
        if (dt != 0L) return dt;
        return parseMonthDay(s);
    }

    private static long parseDateMatch(String s) {
        Matcher m = DATE_RE.matcher(s);
        if (!m.find()) return 0L;
        try {
            int y = Integer.parseInt(m.group(1));
            int mo = Integer.parseInt(m.group(2));
            int d = Integer.parseInt(m.group(3));
            int hh = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
            int mm = m.group(5) == null ? 0 : Integer.parseInt(m.group(5));
            int ss = m.group(6) == null ? 0 : Integer.parseInt(m.group(6));
            String zone = m.group(7);
            return makeEpoch(y, mo, d, hh, mm, ss, zone);
        } catch (Exception e) {
            return 0L;
        }
    }

    private static long makeEpoch(int y, int mo, int d, int hh, int mm, int ss, String zone) {
        if (mo < 1 || mo > 12 || d < 1 || d > 31 || hh > 23 || mm > 59 || ss > 59) return 0L;
        java.util.Calendar cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        cal.clear();
        cal.setLenient(false);
        cal.set(y, mo - 1, d, hh, mm, ss);
        long ms;
        try {
            ms = cal.getTimeInMillis();
        } catch (Exception e) {
            return 0L;
        }
        if (zone == null || zone.isEmpty()) {
            ms -= CN_OFFSET_MS;
        } else if (!"Z".equalsIgnoreCase(zone)) {
            int sign = zone.charAt(0) == '-' ? -1 : 1;
            String z = zone.substring(1).replace(":", "");
            try {
                int oh = Integer.parseInt(z.substring(0, 2));
                int om = z.length() >= 4 ? Integer.parseInt(z.substring(2, 4)) : 0;
                ms -= sign * (oh * 60L + om) * 60000L;
            } catch (Exception e) {
                return 0L;
            }
        }
        return ms;
    }

    private static long parseMonthDay(String s) {
        Matcher m = MD_RE.matcher(s);
        if (!m.find()) return 0L;
        try {
            int mo = Integer.parseInt(m.group(1));
            int d = Integer.parseInt(m.group(2));
            if (mo < 1 || mo > 12 || d < 1 || d > 31) return 0L;
            int hh = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
            int mm = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
            long now = System.currentTimeMillis();
            int year = Integer.parseInt(nowCnString("yyyy"));
            long dt = makeEpoch(year, mo, d, hh, mm, 0, null);
            if (dt > now + 60L * 86400000L) dt = makeEpoch(year - 1, mo, d, hh, mm, 0, null);
            return dt;
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String nowCnString(String pattern) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(pattern, Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("GMT+08:00"));
        return f.format(new java.util.Date());
    }

    private static long extractExpiry(String text) {
        if (text == null) return 0L;
        Matcher m = EXPIRY_RE.matcher(text);
        if (!m.find()) return 0L;
        return parseDateTime(m.group(1));
    }

    private static long extractDateNear(String text) {
        if (text == null) return 0L;
        Matcher m = DATE_RE.matcher(text);
        if (!m.find()) return 0L;
        return parseDateTime(m.group(0));
    }

    private static long extractPageDate(String raw, String text) {
        Matcher m = PAGE_DATE_META_RE.matcher(raw);
        if (m.find()) {
            long dt = parseDateTime(m.group(1));
            if (dt != 0L) return dt;
        }
        m = PAGE_DATE_META_REV_RE.matcher(raw);
        if (m.find()) {
            long dt = parseDateTime(m.group(1));
            if (dt != 0L) return dt;
        }
        m = PAGE_TIME_RE.matcher(raw);
        if (m.find()) {
            long dt = parseDateTime(m.group(1));
            if (dt != 0L) return dt;
        }
        if (text != null && !text.isEmpty()) {
            return extractDateNear(text.substring(0, Math.min(text.length(), 4000)));
        }
        return 0L;
    }

    // ------------------------------------------------------------------
    // HTTP / HTML
    // ------------------------------------------------------------------

    private static HttpResult httpGet(String url, String accept, int timeoutSec) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt <= 1; attempt++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(timeoutSec * 1000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", USER_AGENT);
                conn.setRequestProperty("Accept", accept);
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6");
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setRequestProperty("Cache-Control", "no-cache");
                int code = conn.getResponseCode();
                if (code == 429 || code >= 500) {
                    throw new HttpStatusException(code);
                }
                if (code < 200 || code >= 300) {
                    throw new HttpStatusException(code);
                }
                String charsetName = "UTF-8";
                String ct = conn.getContentType();
                if (ct != null) {
                    Matcher cm = Pattern.compile("charset=([^;\\s]+)", Pattern.CASE_INSENSITIVE).matcher(ct);
                    if (cm.find()) charsetName = cm.group(1).replace("\"", "").trim();
                }
                if ("gb2312".equalsIgnoreCase(charsetName) || "gbk".equalsIgnoreCase(charsetName)) {
                    charsetName = "GB18030";
                }
                Charset cs;
                try {
                    cs = Charset.forName(charsetName);
                } catch (Exception e) {
                    cs = StandardCharsets.UTF_8;
                }
                String text = readLimited(conn.getInputStream(), cs);
                return new HttpResult(text, conn.getURL().toString());
            } catch (Exception e) {
                last = e;
                boolean retryable = e instanceof java.net.SocketTimeoutException
                        || e instanceof java.net.ConnectException
                        || e instanceof java.net.UnknownHostException
                        || (e instanceof HttpStatusException && (((HttpStatusException) e).code == 429
                        || ((HttpStatusException) e).code >= 500));
                if (!retryable || attempt == 1) throw e;
                try { Thread.sleep(800); } catch (InterruptedException ignored) {}
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw last == null ? new RuntimeException("网络错误") : last;
    }

    private static final class HttpStatusException extends Exception {
        final int code;
        HttpStatusException(int code) {
            super("HTTP " + code);
            this.code = code;
        }
    }

    private static String readLimited(InputStream in, Charset cs) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        try {
            while ((n = in.read(buf)) > 0) {
                int allow = Math.min(n, MAX_BYTES - total);
                if (allow > 0) {
                    out.write(buf, 0, allow);
                    total += allow;
                }
                if (total >= MAX_BYTES) break;
            }
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
        return new String(out.toByteArray(), cs);
    }

    public static String htmlToText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = raw;
        s = stripBlocks(s, "script");
        s = stripBlocks(s, "style");
        s = stripBlocks(s, "noscript");
        s = stripBlocks(s, "svg");
        s = stripBlocks(s, "template");
        s = s.replaceAll("(?i)<br\\s*/?>", " ");
        s = s.replaceAll("(?i)</(p|div|li|tr|h[1-6]|section|article)>", " ");
        s = s.replaceAll("<[^>]+>", " ");
        s = decodeEntities(s);
        return WHITESPACE_RE.matcher(s).replaceAll(" ").trim();
    }

    private static String stripBlocks(String s, String tag) {
        return s.replaceAll("(?is)<" + tag + "\\b[^>]*>.*?</" + tag + "\\s*>", " ");
    }

    private static String cleanText(String s) {
        if (s == null) return "";
        String t = s.replaceAll("<[^>]+>", " ");
        t = decodeEntities(t);
        return WHITESPACE_RE.matcher(t).replaceAll(" ").trim();
    }

    public static String decodeEntities(String s) {
        if (s == null || s.indexOf('&') < 0) return s == null ? "" : s;
        Matcher m = ENTITY_RE.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String ent = m.group(1);
            String rep;
            if (ent.startsWith("#")) {
                try {
                    int cp;
                    if (ent.startsWith("#x") || ent.startsWith("#X")) {
                        cp = Integer.parseInt(ent.substring(2), 16);
                    } else {
                        cp = Integer.parseInt(ent.substring(1));
                    }
                    rep = (cp > 0 && Character.isValidCodePoint(cp))
                            ? new String(Character.toChars(cp)) : "";
                } catch (Exception e) {
                    rep = m.group(0);
                }
            } else {
                switch (ent) {
                    case "amp": rep = "&"; break;
                    case "lt": rep = "<"; break;
                    case "gt": rep = ">"; break;
                    case "quot": rep = "\""; break;
                    case "apos": rep = "'"; break;
                    case "nbsp": rep = " "; break;
                    case "mdash": rep = "—"; break;
                    case "ndash": rep = "–"; break;
                    case "hellip": rep = "…"; break;
                    case "ldquo": rep = "“"; break;
                    case "rdquo": rep = "”"; break;
                    case "lsquo": rep = "‘"; break;
                    case "rsquo": rep = "’"; break;
                    case "middot": rep = "·"; break;
                    case "bull": rep = "•"; break;
                    case "times": rep = "×"; break;
                    case "copy": rep = "©"; break;
                    case "reg": rep = "®"; break;
                    default: rep = m.group(0); break;
                }
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // 本地缓存
    // ------------------------------------------------------------------

    public static String encodeCache(List<Obs> codes) {
        JSONArray arr = new JSONArray();
        try {
            for (Obs o : codes) arr.put(o.toJson());
        } catch (Exception ignored) {}
        return arr.toString();
    }

    public static List<Obs> decodeCache(String raw) {
        List<Obs> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(Obs.fromJson(o));
            }
        } catch (Exception ignored) {}
        return out;
    }
}