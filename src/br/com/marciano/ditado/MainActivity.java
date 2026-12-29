package br.com.marciano.ditado;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.util.ArrayList;

// Ditado Acessível para Android, por Marciano dos Santos.
// Página principal só com três coisas: botão Falar, botão Limpar caixa e
// caixa de texto. Todo o resto fica no menu (Mais opções).
//
// Versão 1.2, correção do erro ao finalizar a fala (celular travando e
// leitor de tela sem voz):
// - NUNCA mais mexe no volume do sistema. A 1.1 silenciava a mídia para
//   calar o bip do serviço de voz; em aparelho Xiaomi isso pode deixar
//   o leitor de tela mudo e o celular parecendo travado ao finalizar.
//   Proteger o leitor vem primeiro: o bip do sistema pode soar junto.
// - A caixa de texto não é mais atualizada durante a fala. Atualizar a
//   cada pedaço inundava o leitor de tela. O texto entra uma vez só,
//   já corrigido, quando a fala termina.
// - Reconhecedor novo a cada ditado, destruído ao encerrar, preferindo
//   o serviço de voz do Google quando ele existe no aparelho. Nada de
//   reaproveitar reconhecedor em estado ruim nem de tentar de novo
//   sozinho.
// - Silêncio de fim de fala passado como número inteiro, do jeito que
//   o serviço espera (a 1.1 passava número longo).
// - Todo retorno do reconhecimento protegido: retorno atrasado é
//   ignorado, correção com rede de segurança e nenhuma falha fecha o
//   aplicativo nem mexe no leitor de tela.
// - Sair da tela no meio do ditado não encerra nada à força.
public class MainActivity extends Activity implements RecognitionListener {
    private Button botaoFalar;
    private Button botaoLimpar;
    private EditText caixa;
    private SpeechRecognizer reconhecedor;
    private final Handler vigia = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private boolean ouvindo;
    private boolean encerrando;
    private boolean pronto;
    private boolean bipInicioTocou;
    private boolean bipFimTocou;
    private int sessao;
    private String textoAntes = "";
    private String ultimoParcial = "";
    private long ultimoBipMs;

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        prefs = getSharedPreferences("ditado", MODE_PRIVATE);

        LinearLayout tela = new LinearLayout(this);
        tela.setOrientation(LinearLayout.VERTICAL);
        int margem = dp(16);
        tela.setPadding(margem, margem, margem, margem);

        botaoFalar = new Button(this);
        botaoFalar.setText("Falar");
        botaoFalar.setTextSize(24);
        botaoFalar.setMinHeight(dp(76));
        botaoFalar.setContentDescription("Falar. Toque para ditar");
        botaoFalar.setOnClickListener(v -> {
            try { alternarDitado(); } catch (Throwable ignored) {}
        });
        tela.addView(botaoFalar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        botaoLimpar = new Button(this);
        botaoLimpar.setText("Limpar caixa");
        botaoLimpar.setTextSize(22);
        botaoLimpar.setMinHeight(dp(68));
        botaoLimpar.setContentDescription("Limpar caixa. Apaga o texto e deixa em branco");
        botaoLimpar.setOnClickListener(v -> {
            try { limparCaixa(); } catch (Throwable ignored) {}
        });
        LinearLayout.LayoutParams pLimpar = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pLimpar.topMargin = dp(12);
        tela.addView(botaoLimpar, pLimpar);

        caixa = new EditText(this);
        caixa.setHint("Caixa de texto");
        caixa.setContentDescription("Caixa de texto");
        caixa.setTextSize(20);
        caixa.setGravity(Gravity.TOP | Gravity.START);
        caixa.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        String salvo = "";
        try { salvo = prefs.getString("texto", ""); } catch (Throwable ignored) {}
        if (salvo == null) salvo = "";
        caixa.setText(salvo);
        caixa.setSelection(caixa.getText().length());
        caixa.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                if (!ouvindo) salvar();
            }
        });
        LinearLayout.LayoutParams pCaixa = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        pCaixa.topMargin = dp(12);
        tela.addView(caixa, pCaixa);

        setContentView(tela);
        botaoFalar.requestFocus();
    }

    private int dp(int valor) {
        return Math.round(valor * getResources().getDisplayMetrics().density);
    }

    private void salvar() {
        try {
            prefs.edit().putString("texto", caixa.getText().toString()).apply();
        } catch (Throwable ignored) {}
    }

    // Anúncio curto pelo botão, nunca pela caixa: anunciar pela caixa faz
    // o leitor tentar ler o texto inteiro de novo.
    private void anunciar(String mensagem) {
        try {
            if (botaoFalar != null) botaoFalar.announceForAccessibility(mensagem);
        } catch (Throwable ignored) {}
    }

    private String corrigirSeguro(String texto) {
        try {
            String corrigido = Correcao.limparTexto(texto);
            return corrigido == null ? "" : corrigido;
        } catch (Throwable e) {
            return texto == null ? "" : texto.trim();
        }
    }

    private void limparCaixa() {
        if (ouvindo) cancelarSessao();
        caixa.setText("");
        salvar();
        caixa.requestFocus();
        try {
            caixa.performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        } catch (Throwable ignored) {}
        anunciar("Caixa limpa");
    }

    // ---------- Ditado ----------

    private void alternarDitado() {
        if (ouvindo) {
            if (!encerrando) pararDitado();
            return;
        }
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        comecarDitado();
    }

    @Override
    public void onRequestPermissionsResult(int codigo, String[] permissoes, int[] resultados) {
        super.onRequestPermissionsResult(codigo, permissoes, resultados);
        try {
            if (codigo == 1 && resultados != null && resultados.length > 0
                    && resultados[0] == PackageManager.PERMISSION_GRANTED) {
                comecarDitado();
            } else if (codigo == 1) {
                anunciar("Sem permissão do microfone não dá para ditar. "
                        + "Toque em Falar e permita o microfone.");
            }
        } catch (Throwable ignored) {}
    }

    // Reconhecedor novo a cada ditado. Prefere o serviço de voz do
    // Google, que é o que reconhece português direito; se ele não
    // existir no aparelho, usa o padrão do sistema.
    private SpeechRecognizer criarReconhecedor() {
        ComponentName google = new ComponentName(
                "com.google.android.googlequicksearchbox",
                "com.google.android.voicesearch.serviceapi.GoogleRecognitionService");
        try {
            getPackageManager().getServiceInfo(google, 0);
            SpeechRecognizer r = SpeechRecognizer.createSpeechRecognizer(this, google);
            if (r != null) return r;
        } catch (Throwable ignored) {}
        return SpeechRecognizer.createSpeechRecognizer(this);
    }

    private void comecarDitado() {
        if (ouvindo) return;
        boolean disponivel;
        try {
            disponivel = SpeechRecognizer.isRecognitionAvailable(this);
        } catch (Throwable e) {
            disponivel = false;
        }
        if (!disponivel) {
            anunciar("Este celular não tem reconhecimento de voz. "
                    + "Instale ou ative a voz do Google e tente de novo.");
            return;
        }
        try {
            reconhecedor = criarReconhecedor();
            if (reconhecedor == null) throw new IllegalStateException("sem reconhecedor");
            reconhecedor.setRecognitionListener(this);
        } catch (Throwable e) {
            reconhecedor = null;
            anunciar("Não deu para abrir o reconhecimento de voz. "
                    + "Toque em Falar e tente de novo.");
            return;
        }

        sessao++;
        final int minhaSessao = sessao;
        textoAntes = caixa.getText().toString();
        ultimoParcial = "";
        pronto = false;
        encerrando = false;
        bipInicioTocou = false;
        bipFimTocou = false;

        Intent intencao = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intencao.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intencao.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
        intencao.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intencao.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        // Pausou de falar, fecha rápido. Número inteiro, como o serviço espera.
        intencao.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500);
        intencao.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000);

        ouvindo = true;
        botaoFalar.setText("Parar");
        botaoFalar.setContentDescription("Parar. Toque para terminar de ditar");
        try {
            reconhecedor.startListening(intencao);
        } catch (Throwable e) {
            encerrarSessao(null,
                    "Não deu para começar a ouvir. Toque em Falar e tente de novo.");
            return;
        }
        vigia.postDelayed(() -> {
            try {
                if (ouvindo && sessao == minhaSessao && !pronto) {
                    encerrarSessao(null,
                            "O reconhecimento não respondeu. Toque em Falar e tente de novo.");
                }
            } catch (Throwable ignored) {}
        }, 10000);
    }

    private void pararDitado() {
        encerrando = true;
        final int minhaSessao = sessao;
        try {
            if (reconhecedor != null) reconhecedor.stopListening();
        } catch (Throwable e) {
            String parcial = corrigirSeguro(ultimoParcial);
            encerrarSessao(parcial.isEmpty() ? null : parcial,
                    parcial.isEmpty() ? "Não deu para terminar. Toque em Falar e tente de novo." : null);
            return;
        }
        vigiarFim(minhaSessao);
    }

    private void vigiarFim(final int minhaSessao) {
        vigia.postDelayed(() -> {
            try {
                if (ouvindo && sessao == minhaSessao && encerrando) {
                    String parcial = corrigirSeguro(ultimoParcial);
                    encerrarSessao(parcial.isEmpty() ? null : parcial,
                            parcial.isEmpty() ? "Não entendi. Toque em Falar e tente de novo." : null);
                }
            } catch (Throwable ignored) {}
        }, 6000);
    }

    // Destrói o reconhecedor da sessão encerrada, com uma folga, sem
    // tocar num reconhecedor novo que já tenha sido criado.
    private void destruirReconhecedor() {
        final SpeechRecognizer velho = reconhecedor;
        reconhecedor = null;
        if (velho == null) return;
        vigia.postDelayed(() -> {
            try { velho.cancel(); } catch (Throwable ignored) {}
            try { velho.destroy(); } catch (Throwable ignored) {}
        }, 300);
    }

    private void cancelarSessao() {
        sessao++;
        vigia.removeCallbacksAndMessages(null);
        ouvindo = false;
        encerrando = false;
        destruirReconhecedor();
        botaoFalar.setText("Falar");
        botaoFalar.setContentDescription("Falar. Toque para ditar");
    }

    // Encerra uma única vez: texto corrigido entra na caixa uma vez só,
    // bip de fim, botão Falar de volta. Sem mexer em volume, sem
    // anunciar pela caixa, sem tentar de novo sozinho.
    private void encerrarSessao(String textoCorrigido, String mensagemErro) {
        if (!ouvindo) return;
        ouvindo = false;
        encerrando = false;
        sessao++;
        vigia.removeCallbacksAndMessages(null);
        destruirReconhecedor();
        try {
            botaoFalar.setText("Falar");
            botaoFalar.setContentDescription("Falar. Toque para ditar");
        } catch (Throwable ignored) {}
        if (bipInicioTocou && !bipFimTocou) {
            bipFimTocou = true;
            bip(440, 200);
        }
        try {
            if (textoCorrigido != null && !textoCorrigido.isEmpty()) {
                String novoTexto = juntar(textoAntes, textoCorrigido);
                if (!novoTexto.equals(caixa.getText().toString())) {
                    caixa.setText(novoTexto);
                }
                caixa.setSelection(caixa.getText().length());
                salvar();
                anunciar("Pronto, texto na caixa.");
            } else {
                if (!textoAntes.equals(caixa.getText().toString())) {
                    caixa.setText(textoAntes);
                    caixa.setSelection(caixa.getText().length());
                }
                if (mensagemErro != null) anunciar(mensagemErro);
            }
        } catch (Throwable ignored) {}
    }

    // Bip simples pelo canal de notificação: agudo 880 para começar,
    // grave 440 para terminar. Nunca dois bips colados.
    private void bip(final int frequencia, final int duracaoMs) {
        long agora = System.currentTimeMillis();
        if (agora - ultimoBipMs < 500) return;
        ultimoBipMs = agora;
        new Thread(() -> {
            AudioTrack trilha = null;
            try {
                int taxa = 44100;
                int amostras = taxa * duracaoMs / 1000;
                byte[] som = new byte[amostras * 2];
                for (int i = 0; i < amostras; i++) {
                    double angulo = 2 * Math.PI * frequencia * i / taxa;
                    double envelope = Math.min(1.0,
                            Math.min(i, amostras - i) / (taxa * 0.02));
                    short valor = (short) (Math.sin(angulo) * 16000 * envelope);
                    som[i * 2] = (byte) (valor & 0xff);
                    som[i * 2 + 1] = (byte) ((valor >> 8) & 0xff);
                }
                if (Build.VERSION.SDK_INT >= 23) {
                    trilha = new AudioTrack.Builder()
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                    .build())
                            .setAudioFormat(new AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(taxa)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                    .build())
                            .setBufferSizeInBytes(som.length)
                            .setTransferMode(AudioTrack.MODE_STATIC)
                            .build();
                } else {
                    trilha = new AudioTrack(
                            AudioManager.STREAM_NOTIFICATION, taxa,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            som.length, AudioTrack.MODE_STATIC);
                }
                if (trilha.getState() != AudioTrack.STATE_INITIALIZED) return;
                trilha.write(som, 0, som.length);
                trilha.play();
                Thread.sleep(duracaoMs + 80);
            } catch (Throwable ignored) {
            } finally {
                if (trilha != null) {
                    try { trilha.release(); } catch (Throwable ignored) {}
                }
            }
        }).start();
    }

    private String juntar(String antes, String novo) {
        if (antes == null || antes.isEmpty()) return novo;
        if (antes.endsWith("\n") || antes.endsWith(" ")) return antes + novo;
        return antes + " " + novo;
    }

    // ---------- RecognitionListener ----------
    // Todo retorno protegido. Parcial só fica guardado na memória, sem
    // tocar na caixa nem no leitor durante a fala.

    @Override
    public void onReadyForSpeech(Bundle params) {
        try {
            if (!ouvindo || pronto) return;
            pronto = true;
            if (!bipInicioTocou) {
                bipInicioTocou = true;
                bip(880, 150);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onBeginningOfSpeech() {}

    @Override
    public void onRmsChanged(float rmsdB) {}

    @Override
    public void onBufferReceived(byte[] buffer) {}

    @Override
    public void onEndOfSpeech() {
        try {
            if (!ouvindo || encerrando) return;
            encerrando = true;
            vigiarFim(sessao);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onPartialResults(Bundle parcial) {
        try {
            if (!ouvindo || parcial == null) return;
            ArrayList<String> lista = parcial.getStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION);
            if (lista == null || lista.isEmpty() || lista.get(0) == null) return;
            String texto = lista.get(0).trim();
            if (!texto.isEmpty()) ultimoParcial = texto;
        } catch (Throwable ignored) {}
    }

    @Override
    public void onResults(Bundle resultados) {
        try {
            if (!ouvindo) return;
            String ouvido = "";
            if (resultados != null) {
                ArrayList<String> lista = resultados.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (lista != null && !lista.isEmpty() && lista.get(0) != null)
                    ouvido = lista.get(0);
            }
            if (ouvido.trim().isEmpty()) ouvido = ultimoParcial;
            String corrigido = corrigirSeguro(ouvido);
            if (corrigido.isEmpty()) {
                encerrarSessao(null, "Não entendi. Toque em Falar e tente de novo.");
            } else {
                encerrarSessao(corrigido, null);
            }
        } catch (Throwable e) {
            try { encerrarSessao(null, "Não deu para ditar agora. Toque em Falar e tente de novo."); }
            catch (Throwable ignored) {}
        }
    }

    @Override
    public void onError(int erro) {
        try {
            if (!ouvindo) return;
            String parcial = corrigirSeguro(ultimoParcial);
            if (!parcial.isEmpty()) {
                encerrarSessao(parcial, null);
                return;
            }
            String mensagem;
            switch (erro) {
                case SpeechRecognizer.ERROR_NO_MATCH:
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    mensagem = "Não entendi. Toque em Falar e tente de novo.";
                    break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                case SpeechRecognizer.ERROR_SERVER:
                    mensagem = "Sem internet para reconhecer a voz. "
                            + "Confira a conexão e toque em Falar de novo.";
                    break;
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    mensagem = "Sem permissão do microfone. Toque em Falar e permita.";
                    break;
                case SpeechRecognizer.ERROR_AUDIO:
                    mensagem = "Problema no microfone. Toque em Falar e tente de novo.";
                    break;
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                    mensagem = "O reconhecimento está ocupado. Espere um pouco e toque em Falar.";
                    break;
                default:
                    mensagem = "Não deu para ditar agora. Toque em Falar e tente de novo.";
                    break;
            }
            encerrarSessao(null, mensagem);
        } catch (Throwable e) {
            try { encerrarSessao(null, "Não deu para ditar agora. Toque em Falar e tente de novo."); }
            catch (Throwable ignored) {}
        }
    }

    @Override
    public void onEvent(int tipo, Bundle params) {}

    @Override
    protected void onDestroy() {
        try {
            vigia.removeCallbacksAndMessages(null);
            if (reconhecedor != null) {
                try { reconhecedor.cancel(); } catch (Throwable ignored) {}
                try { reconhecedor.destroy(); } catch (Throwable ignored) {}
                reconhecedor = null;
            }
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    // ---------- Menu: todo o resto fica aqui ----------

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "Copiar texto");
        menu.add(0, 2, 1, "Compartilhar texto");
        menu.add(0, 3, 2, "Sobre o criador");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        try {
            String texto = caixa.getText().toString().trim();
            switch (item.getItemId()) {
                case 1:
                    if (texto.isEmpty()) {
                        anunciar("A caixa está vazia, nada para copiar.");
                    } else {
                        ClipboardManager area = (ClipboardManager)
                                getSystemService(Context.CLIPBOARD_SERVICE);
                        if (area != null) {
                            area.setPrimaryClip(ClipData.newPlainText("Ditado Acessível", texto));
                            anunciar("Texto copiado");
                        }
                    }
                    return true;
                case 2:
                    if (texto.isEmpty()) {
                        anunciar("A caixa está vazia, nada para compartilhar.");
                    } else {
                        Intent enviar = new Intent(Intent.ACTION_SEND);
                        enviar.setType("text/plain");
                        enviar.putExtra(Intent.EXTRA_TEXT, texto);
                        startActivity(Intent.createChooser(enviar, "Compartilhar texto"));
                    }
                    return true;
                case 3:
                    sobreOCriador();
                    return true;
                default:
                    return super.onOptionsItemSelected(item);
            }
        } catch (Throwable e) {
            anunciar("Não deu para fazer isso agora.");
            return true;
        }
    }

    private void sobreOCriador() {
        String bio = "Marciano dos Santos, natural de Maceió, Alagoas. "
                + "Pessoa com deficiência visual, pai de Evelyn, Lucas e Eloá. "
                + "Formado em Análise de Sistemas e em Serviço Social, "
                + "pós-graduado em Docência da Educação e especialista em acessibilidade. "
                + "Professor de aulas online pelo WhatsApp para pessoas com deficiência visual. "
                + "O Elo une pessoas, tecnologia e acessibilidade.";
        new AlertDialog.Builder(this)
                .setTitle("Sobre o criador")
                .setMessage(bio)
                .setPositiveButton("WhatsApp", (dialogo, qual) -> {
                    try {
                        Intent abrir = new Intent(Intent.ACTION_VIEW,
                                Uri.parse("https://wa.me/5582996550478"));
                        startActivity(abrir);
                    } catch (Throwable e) {
                        Toast.makeText(this, "Não deu para abrir o WhatsApp",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Fechar", null)
                .show();
    }
}
