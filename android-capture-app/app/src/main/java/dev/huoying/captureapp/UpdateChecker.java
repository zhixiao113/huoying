package dev.huoying.captureapp;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Verifies both the release checksum and the installed app's signing identity. */
final class UpdateChecker implements AutoCloseable {
    private static final String REPOSITORY = "arena".equals(BuildConfig.BUILD_TYPE)
            ? "zhixiao113/huoying-releases" : "zhixiao113/huoying";
    static final String RELEASE_PAGE = "https://github.com/" + REPOSITORY + "/releases/latest";
    private static final String RELEASES_URL =
            "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";
    private static final Set<String> ALLOWED_HOSTS = Set.of(
            "api.github.com", "github.com", "objects.githubusercontent.com",
            "github-releases.githubusercontent.com", "release-assets.githubusercontent.com");
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_METADATA_BYTES = 2 * 1024 * 1024;
    private static final long MAX_DOWNLOAD_BYTES = 100L * 1024L * 1024L;

    interface Callback {
        void onReady(UpdateInfo info, Uri apkUri);
        default void onNoUpdate(String currentTag, String releaseUrl) {}
        void onFailure(String message, String releaseUrl);
    }

    record UpdateInfo(String tag, String releaseUrl, String apkName, String sha256) {}

    private final Context context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    UpdateChecker(Context context) {
        this.context = context.getApplicationContext();
    }

    void checkAndDownload(Callback callback) {
        if (callback == null) throw new NullPointerException("callback");
        executor.execute(() -> {
            String releaseUrl = RELEASE_PAGE;
            try {
                JSONObject release = getJson(RELEASES_URL);
                String tag = requiredText(release, "tag_name");
                releaseUrl = requiredHttpsUrl(release, "html_url", Set.of("github.com"));
                if (compareVersions(tag, currentVersion()) <= 0) {
                    callback.onNoUpdate(tag, releaseUrl);
                    return;
                }
                JSONArray assets = release.optJSONArray("assets");
                if (assets == null) throw new IOException("latest release has no assets");
                java.util.Map<String, Asset> byName = new java.util.HashMap<>();
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject item = assets.optJSONObject(i);
                    if (item == null) continue;
                    String name = item.optString("name", "");
                    String url = item.optString("browser_download_url", "");
                    if (!name.isBlank()) byName.put(name, new Asset(name, url));
                }
                Asset selectedApk = selectApk(byName);
                Asset selectedHash = selectHash(byName, selectedApk);
                if (selectedApk == null || selectedHash == null) {
                    throw new IOException("release has no APK and SHA-256 assets");
                }
                Asset apk = checkedAsset(selectedApk);
                Asset hash = checkedAsset(selectedHash);
                String expectedHash = readHash(hash.url());
                File staged = downloadApk(apk, expectedHash);
                verifyPackage(staged, tag);
                Uri apkUri = FileProvider.uriForFile(context, staged);
                callback.onReady(new UpdateInfo(tag, releaseUrl, apk.name(), expectedHash), apkUri);
            } catch (Exception error) {
                callback.onFailure(safeMessage(error), releaseUrl);
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void verifyPackage(File apk, String tag) throws IOException {
        PackageManager manager = context.getPackageManager();
        var candidate = manager.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (candidate == null || !context.getPackageName().equals(candidate.packageName)
                || candidate.getLongVersionCode() <= BuildConfig.VERSION_CODE
                || !normalizeTag(tag).equals(candidate.versionName)
                || candidate.signingInfo == null || candidate.signingInfo.hasMultipleSigners()) {
            throw new IOException("安装包与当前应用或发布版本不匹配");
        }
        var signers = candidate.signingInfo.getApkContentsSigners();
        if (signers == null || signers.length != 1 || !manager.hasSigningCertificate(
                candidate.packageName, signers[0].toByteArray(), PackageManager.CERT_INPUT_RAW_X509)) {
            throw new IOException("签名不一致，无法覆盖安装。测试版需先卸载再安装正式版");
        }
    }

    static Intent installerIntent(Context context, Uri apkUri) {
        return new Intent(Intent.ACTION_VIEW)
                .setDataAndType(apkUri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private JSONObject getJson(String url) throws IOException {
        String body = readText(url);
        try {
            return new JSONObject(body);
        } catch (Exception error) {
            throw new IOException("GitHub response is invalid JSON", error);
        }
    }

    private String readHash(String url) throws IOException {
        String text = readText(url).trim();
        String[] parts = text.split("\\s+");
        for (String part : parts) {
            if (part.matches("[0-9a-fA-F]{64}")) return part.toLowerCase(Locale.ROOT);
        }
        throw new IOException("SHA-256 asset has no 64-character digest");
    }

    private File downloadApk(Asset apk, String expectedHash) throws IOException {
        File directory = new File(context.getCacheDir(), "updates");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("cannot create update cache");
        String safeName = "update.apk";
        File target = new File(directory, safeName);
        File temporary = new File(directory, safeName + ".part");
        HttpURLConnection connection = open(apk.url());
        boolean finalized = false;
        try {
            if (connection.getResponseCode() / 100 != 2) throw new IOException("APK download failed: HTTP " + connection.getResponseCode());
            long length = connection.getContentLengthLong();
            if (length > MAX_DOWNLOAD_BYTES) throw new IOException("APK is too large");
            MessageDigest digest = sha256();
            long total = 0;
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[32 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_DOWNLOAD_BYTES) throw new IOException("APK is too large");
                    digest.update(buffer, 0, read);
                    output.write(buffer, 0, read);
                }
            }
            String actual = hex(digest.digest());
            if (!actual.equalsIgnoreCase(expectedHash)) {
                temporary.delete();
                throw new IOException("APK SHA-256 mismatch");
            }
            if (target.exists() && !target.delete()) throw new IOException("cannot replace cached APK");
            if (!temporary.renameTo(target)) throw new IOException("cannot finalize cached APK");
            finalized = true;
            return target;
        } finally {
            connection.disconnect();
            if (!finalized && temporary.exists()) temporary.delete();
        }
    }

    private String readText(String url) throws IOException {
        HttpURLConnection connection = open(url);
        try {
            int response = connection.getResponseCode();
            if (response / 100 != 2) throw new IOException("GitHub request failed: HTTP " + response);
            long length = connection.getContentLengthLong();
            if (length > MAX_METADATA_BYTES) throw new IOException("GitHub response is too large");
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[16 * 1024];
                long total = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (read > MAX_METADATA_BYTES - total) throw new IOException("GitHub response is too large");
                    output.write(buffer, 0, read);
                    total += read;
                }
                return output.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            connection.disconnect();
        }
    }

    private HttpURLConnection open(String urlText) throws IOException {
        String current = checkedUrl(urlText);
        for (int redirect = 0; redirect < 5; redirect++) {
            URL url = new URL(current);
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "HuoyingCaptureDiagnostics/0.1");
            int response = connection.getResponseCode();
            if (response < 300 || response >= 400) return connection;
            String location = connection.getHeaderField("Location");
            connection.disconnect();
            if (location == null || location.isBlank()) throw new IOException("redirect location is missing");
            current = checkedUrl(new URL(url, location).toExternalForm());
        }
        throw new IOException("too many redirects");
    }

    private static String checkedUrl(String value) throws IOException {
        if (value == null || value.isBlank()) throw new IOException("release asset URL is missing");
        return requiredHttpsUrl(value, ALLOWED_HOSTS);
    }

    private static String requiredHttpsUrl(JSONObject object, String key, Set<String> hosts) throws IOException {
        return requiredHttpsUrl(requiredText(object, key), hosts);
    }

    private static String requiredHttpsUrl(String value, Set<String> hosts) throws IOException {
        URL url = new URL(value);
        if (!"https".equalsIgnoreCase(url.getProtocol())
                || (url.getPort() != -1 && url.getPort() != 443)
                || !hosts.contains(url.getHost().toLowerCase(Locale.ROOT))) {
            throw new IOException("URL is outside the HTTPS allowlist");
        }
        return url.toExternalForm();
    }

    private static String requiredText(JSONObject object, String key) throws IOException {
        String value = object.optString(key, "").trim();
        if (value.isEmpty()) throw new IOException("release field is missing: " + key);
        return value;
    }

    private static MessageDigest sha256() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException error) { throw new IOException("SHA-256 unavailable", error); }
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return result.toString();
    }

    private static String safeMessage(Exception error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? "检查更新失败" : message;
    }

    private static Asset selectApk(java.util.Map<String, Asset> assets) throws IOException {
        Asset selected = null;
        for (Asset candidate : assets.values()) {
            String name = candidate.name().toLowerCase(Locale.ROOT);
            if (!name.endsWith(".apk")) continue;
            if (selected != null) throw new IOException("release has multiple APK assets");
            selected = candidate;
        }
        return selected;
    }

    private static Asset selectHash(java.util.Map<String, Asset> assets, Asset apk) throws IOException {
        if (apk == null) return null;
        String apkName = apk.name().toLowerCase(Locale.ROOT);
        for (Asset candidate : assets.values()) {
            String name = candidate.name().toLowerCase(Locale.ROOT);
            if (name.equals(apkName + ".sha256") || name.equals(apkName + ".sha256sum")) {
                return candidate;
            }
        }
        throw new IOException("release has no SHA-256 asset matching the APK");
    }

    private static Asset checkedAsset(Asset asset) throws IOException {
        return new Asset(asset.name(), checkedUrl(asset.url()));
    }

    private static int compareVersions(String remote, String current) {
        Version remoteVersion = Version.parse(remote);
        Version currentVersion = Version.parse(current);
        if (remoteVersion == null || currentVersion == null) {
            // Unknown tag formats are never trusted for an automatic install.
            // A maintainer can still publish a supported vMAJOR.MINOR.PATCH tag.
            return normalizeTag(remote).equals(normalizeTag(current)) ? 0 : -1;
        }
        return remoteVersion.compareTo(currentVersion);
    }

    private static String normalizeTag(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith("v") ? normalized.substring(1) : normalized;
    }

    private record Version(int major, int minor, int patch, String preRelease) implements Comparable<Version> {
        private static Version parse(String value) {
            String normalized = normalizeTag(value);
            String withoutBuild = normalized.split("\\+", 2)[0];
            String[] parts = withoutBuild.split("-", 2);
            String[] numbers = parts[0].split("\\.");
            if (numbers.length != 3) return null;
            if (!parts[0].matches("\\d+\\.\\d+\\.\\d+")) return null;
            String preRelease = parts.length == 2 ? parts[1] : "";
            if (!preRelease.isEmpty()
                    && !preRelease.matches("[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*")) return null;
            try {
                return new Version(Integer.parseInt(numbers[0]), Integer.parseInt(numbers[1]),
                        Integer.parseInt(numbers[2]), preRelease);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }

        @Override
        public int compareTo(Version other) {
            int result = Integer.compare(major, other.major);
            if (result != 0) return result;
            result = Integer.compare(minor, other.minor);
            if (result != 0) return result;
            result = Integer.compare(patch, other.patch);
            if (result != 0) return result;
            if (preRelease.isEmpty() && other.preRelease.isEmpty()) return 0;
            if (preRelease.isEmpty()) return 1;
            if (other.preRelease.isEmpty()) return -1;
            String[] left = preRelease.split("\\.");
            String[] right = other.preRelease.split("\\.");
            int count = Math.min(left.length, right.length);
            for (int i = 0; i < count; i++) {
                String leftPart = left[i];
                String rightPart = right[i];
                boolean leftNumeric = leftPart.matches("\\d+");
                boolean rightNumeric = rightPart.matches("\\d+");
                if (leftNumeric && rightNumeric) {
                    int tokenResult = compareNumericIdentifiers(leftPart, rightPart);
                    if (tokenResult != 0) return tokenResult;
                } else if (leftNumeric != rightNumeric) {
                    return leftNumeric ? -1 : 1;
                } else {
                    int tokenResult = leftPart.compareTo(rightPart);
                    if (tokenResult != 0) return tokenResult;
                }
            }
            return Integer.compare(left.length, right.length);
        }

        private static int compareNumericIdentifiers(String left, String right) {
            String normalizedLeft = left.replaceFirst("^0+(?!$)", "");
            String normalizedRight = right.replaceFirst("^0+(?!$)", "");
            int result = Integer.compare(normalizedLeft.length(), normalizedRight.length());
            return result != 0 ? result : normalizedLeft.compareTo(normalizedRight);
        }
    }

    @SuppressWarnings("deprecation")
    private String currentVersion() {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            return "";
        }
    }

    private record Asset(String name, String url) {}

    @Override
    public void close() { executor.shutdownNow(); }
}
