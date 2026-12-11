package server.bot.brain;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Sentence embeddings from all-MiniLM-L6-v2 (int8 ONNX, 384 dims) inside the server JVM: one shared session, loaded on a background thread at start, freed with the process.
 * The model files live in models/ (not in git or the jar; see BOT-LLM-PLAYER-INTERACTION.md). Missing or broken: one WARN and of() returns null, callers use the hashed vectors.
 */
public final class BotEmbed {
    private static final Logger log = LoggerFactory.getLogger(BotEmbed.class);
    static final int DIM = 384, MAX_TOKENS = 128;
    static final Path MODEL = Path.of("models", "all-MiniLM-L6-v2-int8.onnx"), VOCAB = Path.of("models", "vocab.txt");

    private static volatile BotEmbed instance;
    private static volatile boolean tried;

    private final OrtEnvironment env;
    private final OrtSession session;
    private final Map<String, Integer> vocab;

    private BotEmbed(OrtEnvironment env, OrtSession session, Map<String, Integer> vocab) {
        this.env = env;
        this.session = session;
        this.vocab = vocab;
    }

    /** Loads the model once, on its own thread, so the server start does not wait for it. */
    public static void warm() {
        Thread t = new Thread(BotEmbed::get, "bot-embed-load");
        t.setDaemon(true);
        t.start();
    }

    private static synchronized void get() {
        if (!tried) {
            tried = true;
            try {
                instance = load(MODEL, VOCAB);
                log.info("[llm] embeddings: {} loaded", MODEL.getFileName());
            } catch (Throwable e) { // a missing model or native library must never stop the server
                log.warn("[llm] embeddings: {} not loaded ({}), memory uses the hashed vectors", MODEL, e.toString());
            }
        }
    }

    static BotEmbed load(Path model, Path vocabFile) throws Exception {
        List<String> lines = Files.readAllLines(vocabFile);
        Map<String, Integer> vocab = new HashMap<>(lines.size() * 2);
        for (int i = 0; i < lines.size(); i++) {
            vocab.put(lines.get(i), i);
        }
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
            o.setIntraOpNumThreads(1);
            return new BotEmbed(env, env.createSession(model.toString(), o), vocab);
        }
    }

    /** The unit vector of the text as 384 int8, or null while the model is not (or never) loaded. */
    public static byte[] of(String text) {
        BotEmbed e = instance; // set only by warm(): tests and sims never load the model
        if (e == null) {
            return null;
        }
        try {
            return e.embed(text);
        } catch (Throwable t) {
            log.warn("[llm] embeddings: failed for one text: {}", t.toString());
            return null;
        }
    }

    public static boolean ready() {
        return instance != null;
    }

    byte[] embed(String text) throws Exception {
        int[] ids = tokens(text);
        long[][] id = {new long[ids.length]}, mask = {new long[ids.length]}, type = {new long[ids.length]};
        for (int i = 0; i < ids.length; i++) {
            id[0][i] = ids[i];
            mask[0][i] = 1;
        }
        Map<String, OnnxTensor> in = new HashMap<>();
        try {
            in.put("input_ids", OnnxTensor.createTensor(env, id));
            in.put("attention_mask", OnnxTensor.createTensor(env, mask));
            if (session.getInputNames().contains("token_type_ids")) {
                in.put("token_type_ids", OnnxTensor.createTensor(env, type));
            }
            try (OrtSession.Result r = session.run(in)) {
                float[][][] h = (float[][][]) r.get(0).getValue();
                float[] v = new float[DIM];
                for (float[] tok : h[0]) {
                    for (int d = 0; d < DIM; d++) {
                        v[d] += tok[d];
                    }
                }
                double n = 0;
                for (float x : v) {
                    n += (double) x * x;
                }
                byte[] out = new byte[DIM];
                double s = n > 0 ? 127 / Math.sqrt(n) : 0;
                for (int d = 0; d < DIM; d++) {
                    out[d] = (byte) Math.round(v[d] * s);
                }
                return out;
            }
        } finally {
            in.values().forEach(OnnxTensor::close);
        }
    }

    /** BERT uncased: lowercase, strip accents, split on spaces and punctuation, greedy longest WordPiece, [CLS] ... [SEP]. */
    int[] tokens(String text) {
        List<Integer> out = new ArrayList<>();
        out.add(vocab.get("[CLS]"));
        String t = Normalizer.normalize(text.toLowerCase(), Normalizer.Form.NFD).replaceAll("\\p{Mn}", "");
        for (String w : words(t)) {
            if (out.size() >= MAX_TOKENS - 1) {
                break;
            }
            wordpiece(w, out);
        }
        out.add(vocab.get("[SEP]"));
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    private static List<String> words(String t) {
        List<String> w = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < t.length(); ) {
            int c = t.codePointAt(i);
            i += Character.charCount(c);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                flush(w, cur);
            } else if (isPunct(c)) {
                flush(w, cur);
                w.add(new String(Character.toChars(c)));
            } else {
                cur.appendCodePoint(c);
            }
        }
        flush(w, cur);
        return w;
    }

    private static void flush(List<String> w, StringBuilder cur) {
        if (cur.length() > 0) {
            w.add(cur.toString());
            cur.setLength(0);
        }
    }

    private static boolean isPunct(int c) {
        if ((c >= 33 && c <= 47) || (c >= 58 && c <= 64) || (c >= 91 && c <= 96) || (c >= 123 && c <= 126)) {
            return true;
        }
        int type = Character.getType(c);
        return type == Character.CONNECTOR_PUNCTUATION || type == Character.DASH_PUNCTUATION || type == Character.START_PUNCTUATION || type == Character.END_PUNCTUATION
                || type == Character.INITIAL_QUOTE_PUNCTUATION || type == Character.FINAL_QUOTE_PUNCTUATION || type == Character.OTHER_PUNCTUATION;
    }

    private void wordpiece(String w, List<Integer> out) {
        if (w.length() > 100) {
            out.add(vocab.get("[UNK]"));
            return;
        }
        List<Integer> pieces = new ArrayList<>();
        int start = 0;
        while (start < w.length()) {
            int end = w.length();
            Integer id = null;
            while (start < end) {
                String sub = (start > 0 ? "##" : "") + w.substring(start, end);
                id = vocab.get(sub);
                if (id != null) {
                    break;
                }
                end--;
            }
            if (id == null) {
                out.add(vocab.get("[UNK]"));
                return;
            }
            pieces.add(id);
            start = end;
        }
        out.addAll(pieces);
    }
}
