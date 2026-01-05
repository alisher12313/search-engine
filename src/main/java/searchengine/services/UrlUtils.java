package searchengine.services;

import lombok.Getter;

import java.util.regex.Pattern;

@Getter
public class UrlUtils {
    static final Pattern BINARY_EXT = Pattern.compile(
            ".*\\.(jpg|jpeg|png|gif|bmp|svg|pdf|doc|docx|xls|xlsx|zip|rar)(\\?.*)?$",
            Pattern.CASE_INSENSITIVE
    );
    private UrlUtils(){}

    public static String getPathFromUrl(String url, String root) {
        String path = url.replaceFirst(root, "");
        if (path.isEmpty()) {
            path = "/";
        }
        return path;
    }
}
