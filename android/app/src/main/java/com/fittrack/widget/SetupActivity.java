package com.fittrack.widget;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.IOException;
import org.json.JSONException;

/** Tela unica: endereco do FitTrack e login. */
public class SetupActivity extends Activity {

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Store store = new Store(this);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad * 2, pad, pad);

        TextView intro = new TextView(this);
        intro.setText("Conecte o widget à sua conta. Depois, adicione o widget FitTrack na tela inicial.");
        intro.setTextSize(16);
        layout.addView(intro);

        EditText server = field(layout, "Endereço do site (https://…)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText email = field(layout, "E-mail",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText password = field(layout, "Senha",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        server.setText(store.server());
        email.setText(store.email());

        Button button = new Button(this);
        button.setText("Conectar");
        layout.addView(button);
        TextView status = new TextView(this);
        layout.addView(status);

        button.setOnClickListener(v -> {
            String url = server.getText().toString().trim().replaceAll("/+$", "");
            if (!url.contains("://")) {
                url = "https://" + url;
            }
            if (!url.startsWith("https://")) {
                status.setText("Use um endereço https.");
                return;
            }
            String address = url;
            String user = email.getText().toString().trim();
            String secret = password.getText().toString();
            button.setEnabled(false);
            status.setText("Conectando… (pode levar um minuto se o servidor estiver dormindo)");
            new Thread(() -> {
                String result;
                try {
                    new Api(getApplicationContext()).login(address, user, secret);
                    WorkoutWidget.refresh(getApplicationContext());
                    result = "Conectado. Pode adicionar o widget na tela inicial.";
                } catch (Api.ApiException e) {
                    result = e.getMessage();
                } catch (IOException | JSONException e) {
                    result = "Não consegui conectar. Confira o endereço e tente de novo.";
                }
                String message = result;
                runOnUiThread(() -> {
                    status.setText(message);
                    button.setEnabled(true);
                });
            }).start();
        });

        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
    }

    private EditText field(LinearLayout layout, String hint, int inputType) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setInputType(inputType);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_YES);
        layout.addView(field);
        return field;
    }
}
