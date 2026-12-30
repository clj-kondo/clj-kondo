package clj_kondo.wasm;

import clojure.lang.IFn;
import org.graalvm.webimage.api.JS;
import org.graalvm.webimage.api.JSString;

public class Bridge {
    @FunctionalInterface
    public interface Lint {
        Object call(Object code, Object lang, Object config);
    }

    private static String string(Object o) {
        return o instanceof JSString s ? s.asString() : String.valueOf(o);
    }

    @JS(args = {"f"}, value = """
        const lint = (code, {lang = 'clj', config = '{}'} = {}) => {
          try {
            return JSON.parse(String(f(code, lang, config)));
          } catch (e) {
            return {error: String(e)};
          }
        };
        globalThis.cljKondo = {lint};
        if (typeof WorkerGlobalScope !== 'undefined') {
          globalThis.onmessage = ({data: {id, code, lang, config}}) =>
            globalThis.postMessage({id, result: lint(code, {lang, config})});
          globalThis.postMessage({ready: true});
        }
        """)
    private static native void export0(Lint f);

    public static void export(IFn lint) {
        export0((code, lang, config) ->
            JSString.of((String) lint.invoke(string(code), string(lang), string(config))));
    }
}
