package br.com.marciano.ditado;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Mesma correção de palavras do Ditado Acessível do Windows (1.6):
// pontuação falada vira sinal, nomes do dia a dia do Marciano corrigem,
// espaços e maiúsculas arrumados, frase sem ponto final ganha ponto.
public class Correcao {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS;

    private static String trocar(String texto, String padrao, String reposicao) {
        return Pattern.compile(padrao, FLAGS).matcher(texto)
                .replaceAll(Matcher.quoteReplacement(reposicao));
    }

    public static String limparTexto(String texto) {
        if (texto == null || texto.trim().isEmpty()) return "";
        texto = texto.replace("\r", " ").replace("\n", " ").trim();
        texto = texto.replaceAll("\\s+", " ");
        String[][] correcoes = {
            // Exemplo real do Marciano: ditou "Maceió é lindo demais, mas
            // faz muito calor por aqui" e saiu "Mas, sei ó, é lindo demais".
            {"\\bmas,?\\s+sei\\s+[óo],?\\s+é\\b", "Maceió é"},
            {"\\bmais,?\\s+sei\\s+[óo],?\\s+é\\b", "Maceió é"},
            {"\\bma,?\\s+sei\\s+[óo],?\\s+é\\b", "Maceió é"},
            {"\\bmas,?\\s+sei\\s+[óo],?\\s+(?=fica\\b|está\\b|tá\\b|faz\\b|tem\\b)", "Maceió "},
            {"\\bmais,?\\s+sei\\s+[óo],?\\s+(?=fica\\b|está\\b|tá\\b|faz\\b|tem\\b)", "Maceió "},
            {"\\bmacei\\s+[óo]\\b", "Maceió"},
            {"\\bmassei[óo]\\b", "Maceió"},
            {"\\bmasseio\\b", "Maceió"},
            {"\\bMaciano\\b", "Marciano"},
            {"\\bMarsiano\\b", "Marciano"},
            {"\\bmarciano dos santos\\b", "Marciano dos Santos"},
            {"\\bMarciano de Santos\\b", "Marciano dos Santos"},
            {"\\bMarciano dos Santo\\b", "Marciano dos Santos"},
            {"\\bMarciano de Santo\\b", "Marciano dos Santos"},
            {"\\bmarciano\\b", "Marciano"},
            {"\\bda Vicente Visual\\b", "deficiente visual"},
            {"\\bde Vicente Visual\\b", "deficiente visual"},
            {"\\bVicente Visual\\b", "deficiente visual"},
            {"\\bdaficiente visual\\b", "deficiente visual"},
            {"\\bdeficiênte visual\\b", "deficiente visual"},
            {"\\bdeficiente visuais\\b", "deficientes visuais"},
            {"\\bsegos\\b", "cegos"},
            {"\\bsego\\b", "cego"},
            {"\\bsegas\\b", "cegas"},
            {"\\bsega\\b", "cega"},
            {"\\bacessivilidade\\b", "acessibilidade"},
            {"\\bene vê dê a\\b", "NVDA"},
            {"\\bem vê dê a\\b", "NVDA"},
            {"\\bn v d a\\b", "NVDA"},
            {"\\bnvda\\b", "NVDA"},
            {"\\bdos vox\\b", "Dosvox"},
            {"\\bdois vox\\b", "Dosvox"},
            {"\\bdos box\\b", "Dosvox"},
            {"\\bdosvox\\b", "Dosvox"},
            {"\\bwhats app\\b", "WhatsApp"},
            {"\\buatsap\\b", "WhatsApp"},
            {"\\bwhatsapp\\b", "WhatsApp"},
            {"\\belo voz\\b", "Elo Voz"},
            {"\\bmuse\\b", "Muse"},
            {"\\bmaceió\\b", "Maceió"},
            {"\\bmaceio\\b", "Maceió"},
            {"\\bpajunçara\\b", "Pajuçara"},
            {"\\bpaju\\s+sara\\b", "Pajuçara"},
            {"\\bpajuçara\\b", "Pajuçara"},
            {"\\bponta\\s+verde\\b", "Ponta Verde"},
            {"\\balagoas\\b", "Alagoas"}
        };
        for (String[] c : correcoes) texto = trocar(texto, c[0], c[1]);
        String[][] trocas = {
            {" ponto de interrogação", "?"}, {" ponto de interrogacao", "?"},
            {" ponto de exclamação", "!"}, {" ponto de exclamacao", "!"},
            {" ponto final", "."}, {" dois pontos", ":"},
            {" ponto e vírgula", ";"}, {" ponto e virgula", ";"},
            {" vírgula", ","}, {" virgula", ","},
            {" novo parágrafo", "\n\n"}, {" novo paragrafo", "\n\n"},
            {" nova linha", "\n"}
        };
        for (String[] t : trocas)
            texto = trocar(texto, Pattern.quote(t[0]) + "(?=[\\s\\.,;:!?]|$)", t[1]);
        texto = texto.replaceAll("\\s+([,.;:!?])", "$1");
        texto = texto.replaceAll(",\\s*,+", ",");
        texto = texto.replaceAll(",\\s*([.!?;:])", "$1");
        texto = texto.replaceAll("([.!?])\\s*,+", "$1");
        texto = texto.replaceAll("!{2,}", "!");
        texto = texto.replaceAll("\\?{2,}", "?");
        texto = texto.replaceAll("(?<!\\.)\\.\\.(?!\\.)", ".");
        // Vírgula antes do "mas" de oposição quando falta.
        texto = Pattern.compile("(?<=\\w)\\s+mas\\s+(?=\\w)", FLAGS)
                .matcher(texto).replaceAll(", mas ");
        texto = texto.replaceAll("^[\\s,.;:!?]+", "");
        texto = texto.replaceAll("(?<!\\d)([,.;:!?])(?!\\d)([^\\s\\n,.;:!?])", "$1 $2");
        texto = texto.replaceAll("\\s*\\n\\s*", "\n");
        texto = texto.trim();
        if (!texto.isEmpty() && Character.isLetter(texto.charAt(0)))
            texto = Character.toUpperCase(texto.charAt(0)) + texto.substring(1);
        texto = maiusculaDepois(texto, "([.!?]\\s+)([a-záàâãéêíóôõúç])");
        texto = maiusculaDepois(texto, "(\\n\\s*)([a-záàâãéêíóôõúç])");
        if (!texto.isEmpty() && ".!?…".indexOf(texto.charAt(texto.length() - 1)) < 0)
            texto += ".";
        return texto;
    }

    private static String maiusculaDepois(String texto, String padrao) {
        Matcher m = Pattern.compile(padrao).matcher(texto);
        StringBuffer sb = new StringBuffer();
        while (m.find())
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    m.group(1) + Character.toUpperCase(m.group(2).charAt(0))));
        m.appendTail(sb);
        return sb.toString();
    }
}
