(ns clj-kondo.impl.hooks
  "Replaces src/clj_kondo/impl/hooks.clj in the WebAssembly build, without SCI."
  {:no-doc true})

(defn hook-fn [_ctx _config _ns-sym _var-sym _expr-meta]
  nil)

(defn call-hook [hook-fn opts]
  (hook-fn opts))

(defn annotate [node _original-meta]
  node)
