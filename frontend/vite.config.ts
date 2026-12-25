import { defineConfig, loadEnv } from "vite";
import { createHmac } from "node:crypto";
const target = process.env.BACKEND_URL || "http://127.0.0.1:8080";
export default defineConfig(({ mode }) => {
  const secret = loadEnv(mode, "..", "WEBHOOK_SECRET").WEBHOOK_SECRET;
  return {
    server: { host: "127.0.0.1", cors: false, proxy: { "/api/": target } },
    plugins: [
      {
        name: "local-test-payment",
        configureServer(server) {
          server.middlewares.use("/demo-pay", async (req, res) => {
            res.setHeader("Content-Type", "application/json");
            try {
              const id = req.headers["x-order"];
              const authorization = req.headers.authorization;
              if (
                req.method !== "POST" ||
                !authorization ||
                typeof id !== "string" ||
                !/^([a-f0-9-]{36})$/.test(id) ||
                req.headers.origin !== "http://" + req.headers.host
              )
                throw Error();
              if (!secret)
                throw Error(
                  "Set WEBHOOK_SECRET in the root .env and restart Vite.",
                );
              const get = async (path: string) => {
                const r = await fetch(target + "/api/" + path, {
                  headers: { authorization },
                });
                if (!r.ok) throw Error();
                return r.json();
              };
              const [me, o] = await Promise.all([
                get("auth/me"),
                get("orders/" + id),
              ]);
              if (me.role !== "CUSTOMER" || me.id !== o.customer_id)
                throw Error();
              if (o.payment_status !== "PAID") {
                const body = JSON.stringify({
                  id,
                  type: "payment.succeeded",
                  data: { order_id: id, amount: o.total },
                });
                const t = Math.floor(Date.now() / 1000);
                const mac = createHmac("sha256", secret)
                  .update(t + "." + body)
                  .digest("hex");
                const r = await fetch(target + "/api/payments/webhook", {
                  method: "POST",
                  body,
                  headers: {
                    "Content-Type": "application/json",
                    "X-Signature": "t=" + t + ",v1=" + mac,
                  },
                });
                if (!r.ok) throw Error();
              }
              res.end("{}");
            } catch (e) {
              res.statusCode = 400;
              res.end(
                JSON.stringify({
                  error: {
                    message:
                      e instanceof Error && e.message.startsWith("Set WEBHOOK")
                        ? e.message
                        : "Mock payment failed. Check the backend and webhook secret.",
                  },
                }),
              );
            }
          });
        },
      },
    ],
  };
});
