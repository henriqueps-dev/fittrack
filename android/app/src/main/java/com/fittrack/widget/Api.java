package com.fittrack.widget;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;

/** Chamadas a API do FitTrack. Refaz o login sozinho quando o token expira. */
final class Api {

    static final class ApiException extends Exception {
        final int status;

        ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private final Store store;

    Api(Context context) {
        store = new Store(context);
    }

    void login(String server, String email, String password) throws IOException, JSONException, ApiException {
        JSONObject body = new JSONObject().put("email", email).put("password", password);
        String response = send(server, "POST", "/auth/login", body, null);
        store.saveLogin(server, email, password, new JSONObject(response).getString("token"));
    }

    /** Devolve o corpo da resposta; vazio quando o servidor responde 204. */
    String call(String method, String path, JSONObject body) throws IOException, JSONException, ApiException {
        try {
            return send(store.server(), method, path, body, store.token());
        } catch (ApiException e) {
            if (e.status != 401 && e.status != 403) {
                throw e;
            }
            login(store.server(), store.email(), store.password());
            return send(store.server(), method, path, body, store.token());
        }
    }

    private static String send(String server, String method, String path, JSONObject body, String token)
            throws IOException, ApiException {
        HttpURLConnection c = (HttpURLConnection) new URL(server + "/api" + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(10_000);
            c.setReadTimeout(25_000);
            c.setRequestProperty("Accept", "application/json");
            if (token != null) {
                c.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = c.getResponseCode();
            String response = read(status < 400 ? c.getInputStream() : c.getErrorStream());
            if (status >= 400) {
                throw new ApiException(status, errorMessage(response, status));
            }
            return response;
        } finally {
            c.disconnect();
        }
    }

    private static String errorMessage(String response, int status) {
        try {
            JSONObject json = new JSONObject(response);
            String message = json.optString("message", json.optString("detail"));
            if (!message.isEmpty()) {
                return message;
            }
        } catch (JSONException ignored) {
            // resposta que nao e JSON
        }
        return "Erro " + status;
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = stream.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
