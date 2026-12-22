package com.open.origin;

import java.net.URI;

/** Uses a single API prefix for both the raw Responses client and Spring AI. */
public final class AiEndpoints {
    private AiEndpoints() { }

    public static String apiBase(String url) {
        String base = url.strip().replaceAll("/+$", "");
        for (String endpoint : new String[]{"/chat/completions", "/responses", "/embeddings"}) {
            if (base.endsWith(endpoint)) {
                base = base.substring(0, base.length() - endpoint.length());
                break;
            }
        }
        return URI.create(base).getPath().isEmpty() ? base + "/v1" : base;
    }

    public static String responses(String url) { return apiBase(url) + "/responses"; }
}
