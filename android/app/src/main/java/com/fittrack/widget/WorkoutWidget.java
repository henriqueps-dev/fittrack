package com.fittrack.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;
import java.io.IOException;
import java.text.DecimalFormat;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Widget do treino. Cada toque busca o estado atual no servidor antes de alterar,
 * para nao sobrescrever o que foi feito no app.
 */
public class WorkoutWidget extends AppWidgetProvider {

    private static final String PREV = "com.fittrack.widget.PREV";
    private static final String MAIN = "com.fittrack.widget.MAIN";
    private static final String NEXT = "com.fittrack.widget.NEXT";
    private static final String FINISH = "com.fittrack.widget.FINISH";
    private static final String REFRESH = "com.fittrack.widget.REFRESH";
    private static final long CONFIRM_WINDOW_MS = 30_000;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static volatile boolean busy;

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        run(context, REFRESH);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (action != null && action.startsWith("com.fittrack.widget.")) {
            run(context, action);
        } else {
            super.onReceive(context, intent);
        }
    }

    static void refresh(Context context) {
        context.sendBroadcast(new Intent(context, WorkoutWidget.class).setAction(REFRESH));
    }

    private void run(Context context, String action) {
        // toques repetidos enquanto o servidor responde sao ignorados
        if (busy) {
            return;
        }
        busy = true;
        Context app = context.getApplicationContext();
        PendingResult pending = goAsync();
        EXECUTOR.execute(() -> {
            try {
                handle(app, action);
            } finally {
                busy = false;
                pending.finish();
            }
        });
    }

    private void handle(Context context, String action) {
        Store store = new Store(context);
        if (!store.loggedIn()) {
            showMessage(context, "Toque para conectar", "Entre com sua conta do FitTrack");
            return;
        }
        if (!REFRESH.equals(action)) {
            showStatus(context, "Carregando…");
        }
        try {
            Api api = new Api(context);
            String active = api.call("GET", "/sessions/active", null);
            if (active.isEmpty()) {
                idle(context, store, api, action);
            } else {
                training(context, store, api, new JSONObject(active), action);
            }
        } catch (Api.ApiException e) {
            showMessage(context, "Não deu certo", e.getMessage());
        } catch (IOException e) {
            showMessage(context, "Sem resposta do servidor", "Ele pode estar acordando. Toque em Atualizar para tentar de novo.");
        } catch (JSONException e) {
            showMessage(context, "Resposta inesperada", "Confira o endereço do servidor no app.");
        }
    }

    /** Sem treino em andamento: escolher qual iniciar. */
    private void idle(Context context, Store store, Api api, String action)
            throws IOException, JSONException, Api.ApiException {
        JSONArray workouts = new JSONArray(api.call("GET", "/workouts", null));
        if (workouts.length() == 0) {
            showMessage(context, "Nenhum treino", "Monte um treino no app primeiro.");
            return;
        }
        int index = store.prefs.getInt("workout", 0);
        if (PREV.equals(action)) {
            index--;
        } else if (NEXT.equals(action)) {
            index++;
        }
        index = Math.floorMod(index, workouts.length());
        store.prefs.edit().putInt("workout", index).remove("restUntil").apply();
        JSONObject workout = workouts.getJSONObject(index);

        if (MAIN.equals(action)) {
            JSONObject body = new JSONObject()
                    .put("workoutId", workout.getLong("id"))
                    .put("clientId", java.util.UUID.randomUUID().toString());
            JSONObject session = new JSONObject(api.call("POST", "/sessions/start", body));
            training(context, store, api, session, REFRESH);
            return;
        }

        RemoteViews views = base(context);
        views.setTextViewText(R.id.header, "Escolha o treino · " + (index + 1) + "/" + workouts.length());
        views.setTextViewText(R.id.title, workout.getString("name"));
        views.setTextViewText(R.id.detail, workout.getJSONArray("exercises").length() + " exercícios");
        views.setTextViewText(R.id.main, "Iniciar treino");
        views.setViewVisibility(R.id.finish, View.GONE);
        push(context, views);
    }

    private void training(Context context, Store store, Api api, JSONObject session, String action)
            throws IOException, JSONException, Api.ApiException {
        JSONArray exercises = session.getJSONArray("exercises");
        String clientId = session.getString("clientId");
        SharedPreferences prefs = store.prefs;
        int cursor = clientId.equals(prefs.getString("session", null))
                ? prefs.getInt("cursor", 0)
                : firstOpen(exercises);
        cursor = Math.max(0, Math.min(cursor, exercises.length() - 1));
        long restUntil = prefs.getLong("restUntil", 0);
        boolean confirming = false;
        if (!FINISH.equals(action)) {
            prefs.edit().remove("finishTap").apply();
        }

        if (PREV.equals(action)) {
            cursor = Math.max(0, cursor - 1);
        } else if (NEXT.equals(action)) {
            cursor = Math.min(exercises.length() - 1, cursor + 1);
        } else if (MAIN.equals(action)) {
            JSONObject exercise = exercises.getJSONObject(cursor);
            JSONObject set = openSet(exercise);
            if (set == null) {
                cursor = nextOpen(exercises, cursor);
            } else {
                set.put("completed", true).put("completedAt", Instant.now().toString());
                session = new JSONObject(api.call("PUT", "/sessions/progress", payload(session, null)));
                restUntil = System.currentTimeMillis() + exercise.getInt("restSeconds") * 1000L;
                if (openSet(exercise) == null) {
                    cursor = nextOpen(exercises, cursor);
                }
                exercises = session.getJSONArray("exercises");
            }
        } else if (FINISH.equals(action)) {
            if (System.currentTimeMillis() - prefs.getLong("finishTap", 0) <= CONFIRM_WINDOW_MS) {
                api.call("POST", "/sessions/finish", payload(session, Instant.now().toString()));
                prefs.edit().remove("session").remove("restUntil").remove("finishTap").apply();
                showMessage(context, "Treino finalizado", "Toque em Atualizar para escolher o próximo.");
                return;
            }
            prefs.edit().putLong("finishTap", System.currentTimeMillis()).apply();
            confirming = true;
        }

        prefs.edit().putString("session", clientId).putInt("cursor", cursor).putLong("restUntil", restUntil).apply();

        JSONObject exercise = exercises.getJSONObject(cursor);
        JSONArray sets = exercise.getJSONArray("sets");
        JSONObject set = openSet(exercise);
        String detail;
        if (exercise.getBoolean("skipped")) {
            detail = "Exercício pulado";
        } else if (set == null) {
            detail = "Todas as " + sets.length() + " séries feitas ✓";
        } else {
            detail = "Série " + set.getInt("setNumber") + "/" + sets.length() + " · "
                    + set.getInt("reps") + " reps · "
                    + new DecimalFormat("0.##").format(set.getDouble("weightKg")) + " kg";
        }

        RemoteViews views = base(context);
        views.setTextViewText(R.id.header, session.getString("workoutName") + " · " + (cursor + 1) + "/" + exercises.length());
        views.setTextViewText(R.id.title, exercise.getJSONObject("exercise").getString("name"));
        views.setTextViewText(R.id.detail, confirming ? "Toque em Fim de novo para finalizar" : detail);
        views.setTextViewText(R.id.main, set == null ? "Próximo" : "Série feita");
        long left = restUntil - System.currentTimeMillis();
        if (left > 0) {
            views.setViewVisibility(R.id.rest, View.VISIBLE);
            views.setChronometerCountDown(R.id.rest, true);
            views.setChronometer(R.id.rest, SystemClock.elapsedRealtime() + left, "Descanso %s", true);
        }
        push(context, views);
    }

    /** Primeira serie por fazer, ou null se o exercicio acabou ou foi pulado. */
    private static JSONObject openSet(JSONObject exercise) throws JSONException {
        if (exercise.getBoolean("skipped")) {
            return null;
        }
        JSONArray sets = exercise.getJSONArray("sets");
        for (int i = 0; i < sets.length(); i++) {
            if (!sets.getJSONObject(i).getBoolean("completed")) {
                return sets.getJSONObject(i);
            }
        }
        return null;
    }

    private static int firstOpen(JSONArray exercises) throws JSONException {
        for (int i = 0; i < exercises.length(); i++) {
            if (openSet(exercises.getJSONObject(i)) != null) {
                return i;
            }
        }
        return 0;
    }

    /** Proximo exercicio pendente depois do atual, voltando ao inicio se preciso. */
    private static int nextOpen(JSONArray exercises, int cursor) throws JSONException {
        for (int step = 1; step < exercises.length(); step++) {
            int i = (cursor + step) % exercises.length();
            if (openSet(exercises.getJSONObject(i)) != null) {
                return i;
            }
        }
        return cursor;
    }

    /** Mesmo formato que o app envia (SessionPayload). */
    private static JSONObject payload(JSONObject session, String finishedAt) throws JSONException {
        JSONArray source = session.getJSONArray("exercises");
        JSONArray exercises = new JSONArray();
        for (int i = 0; i < source.length(); i++) {
            JSONObject e = source.getJSONObject(i);
            exercises.put(new JSONObject()
                    .put("exerciseId", e.getJSONObject("exercise").getLong("id"))
                    .put("order", e.getInt("order"))
                    .put("plannedReps", e.getInt("plannedReps"))
                    .put("restSeconds", e.getInt("restSeconds"))
                    .put("skipped", e.getBoolean("skipped"))
                    .put("sets", e.getJSONArray("sets")));
        }
        // put() com valor null omite a chave, que e como a API trata campos vazios
        return new JSONObject()
                .put("clientId", session.getString("clientId"))
                .put("workoutId", session.opt("workoutId"))
                .put("workoutName", session.getString("workoutName"))
                .put("startedAt", session.getString("startedAt"))
                .put("finishedAt", finishedAt)
                .put("notes", session.opt("notes"))
                .put("exercises", exercises);
    }

    private static RemoteViews base(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget);
        views.setOnClickPendingIntent(R.id.prev, broadcast(context, PREV));
        views.setOnClickPendingIntent(R.id.main, broadcast(context, MAIN));
        views.setOnClickPendingIntent(R.id.next, broadcast(context, NEXT));
        views.setOnClickPendingIntent(R.id.finish, broadcast(context, FINISH));
        views.setOnClickPendingIntent(R.id.title, openSetup(context));
        views.setViewVisibility(R.id.finish, View.VISIBLE);
        views.setViewVisibility(R.id.rest, View.GONE);
        return views;
    }

    private static void showMessage(Context context, String title, String detail) {
        boolean loggedIn = new Store(context).loggedIn();
        RemoteViews views = base(context);
        views.setTextViewText(R.id.header, "FITTRACK");
        views.setTextViewText(R.id.title, title);
        views.setTextViewText(R.id.detail, detail);
        views.setTextViewText(R.id.main, loggedIn ? "Atualizar" : "Conectar");
        views.setOnClickPendingIntent(R.id.main, loggedIn ? broadcast(context, REFRESH) : openSetup(context));
        views.setViewVisibility(R.id.finish, View.GONE);
        push(context, views);
    }

    private static void showStatus(Context context, String status) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget);
        views.setTextViewText(R.id.header, status);
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        manager.partiallyUpdateAppWidget(manager.getAppWidgetIds(new ComponentName(context, WorkoutWidget.class)), views);
    }

    private static void push(Context context, RemoteViews views) {
        AppWidgetManager.getInstance(context)
                .updateAppWidget(new ComponentName(context, WorkoutWidget.class), views);
    }

    private static PendingIntent broadcast(Context context, String action) {
        Intent intent = new Intent(context, WorkoutWidget.class).setAction(action);
        return PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent openSetup(Context context) {
        return PendingIntent.getActivity(context, 0, new Intent(context, SetupActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
