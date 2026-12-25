import { useEffect, useRef, useState } from "react";
import L from "leaflet";
import "leaflet/dist/leaflet.css";
import { api, stream, terminal, pay, Trip } from "./api";
function Route({ trip: t, s }: { trip: Trip; s: any }) {
  const div = useRef<HTMLDivElement>(null);
  const rider = useRef<L.CircleMarker | null>(null);
  const map = useRef<L.Map | null>(null);
  useEffect(() => {
    const m = L.map(div.current!).fitBounds(L.latLngBounds(t.near, t.to), {
      padding: [25, 25],
    });
    map.current = m;
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
      attribution:
        '© <a href="https://openstreetmap.org/copyright">OpenStreetMap</a>',
    }).addTo(m);
    L.polyline([t.near, t.to], { color: "#ef3932", dashArray: "6 6" }).addTo(m);
    [t.near, t.to].forEach((p, i) =>
      L.circleMarker(p, {
        radius: 7,
        color: "white",
        fillColor: i ? "#121212" : "#ef3932",
        fillOpacity: 1,
      })
        .bindTooltip(i ? "Home" : "Kitchen")
        .addTo(m),
    );
    return () => {
      m.remove();
      rider.current = null;
    };
  }, [t]);
  useEffect(() => {
    rider.current?.remove();
    if (s.lat != null && s.lng != null && s.online !== false)
      rider.current = L.circleMarker([s.lat, s.lng], {
        radius: 10,
        color: "white",
        fillColor: "#1769ff",
        fillOpacity: 1,
      })
        .bindTooltip("Rider")
        .addTo(map.current!);
  }, [s]);
  return <div ref={div} style={{ height: 210, borderRadius: 16 }} />;
}
export function Tracking({
  trip: t,
  visible,
  finish,
}: {
  trip: Trip;
  visible: boolean;
  finish: () => void;
}) {
  const [s, set] = useState<any>({});
  const [auto, toggle] = useState(true),
    [error, fail] = useState(""),
    [answer, reply] = useState("");
  const [offer, show] = useState(""),
    [busy, lock] = useState(false);
  const path = "/orders/" + t.id,
    rp = "/riders/" + t.rider.id,
    done = terminal(s.status);
  // Clear previous support guidance when the live order advances.
  useEffect(() => {
    reply("");
  }, [s.status, s.rider_id, s.payment_status]);
  const step = useRef(0);
  const refresh = async () => {
    const o = await api(path, t.customer);
    set((old: any) => ({ ...old, ...o }));
  };
  useEffect(() => {
    const c = new AbortController();
    let timer: number;
    async function connect() {
      try {
        await stream(t, c.signal, (v) => set((old: any) => ({ ...old, ...v })));
      } catch {}
      if (!c.signal.aborted) timer = window.setTimeout(connect, 2500);
    }
    if (!done) connect();
    refresh().catch((e) => fail(e.message));
    if (done) finish();
    const id = setInterval(() => refresh().catch((e) => fail(e.message)), 3000);
    return () => {
      clearInterval(id);
      clearTimeout(timer);
      c.abort();
    };
  }, [done]);
  const ping = () =>
    api(rp + "/location", t.rider, {
      lat: t.near.lat + ((t.to.lat - t.near.lat) * step.current) / 6,
      lng: t.near.lng + ((t.to.lng - t.near.lng) * step.current) / 6,
    });
  useEffect(() => {
    if (done || !s.status || s.payment_status !== "PAID") return;
    const tick = async () => {
      if (s.status === "PICKED_UP")
        step.current = Math.min(6, step.current + 1);
      await ping();
    };
    tick().catch((e) => fail(e.message));
    const timer = setInterval(() => tick().catch((e) => fail(e.message)), 5000);
    return () => clearInterval(timer);
  }, [done, s.status, s.payment_status]);
  useEffect(() => {
    if (s.status !== "READY" || s.rider_id) return;
    async function poll() {
      const data = await api(rp + "/offers", t.rider);
      show(data.offers.find((o: any) => o.order_id === t.id)?.offer_id || "");
    }
    const id = setInterval(() => poll().catch((e) => fail(e.message)), 1200);
    return () => clearInterval(id);
  }, [s.status, s.rider_id]);
  const action =
    s.status === "PLACED"
      ? s.payment_status === "PAID"
        ? "ACCEPTED"
        : "PAY"
      : s.status === "ACCEPTED"
        ? "READY"
        : s.status === "READY"
          ? s.rider_id === t.rider.id
            ? "PICKED_UP"
            : offer
              ? "OFFER"
              : ""
          : s.status === "PICKED_UP"
            ? "DELIVERED"
            : "";
  const labels: Record<string, string> = {
    PAY: "Retry mock payment",
    ACCEPTED: "Restaurant · Accept",
    READY: "Restaurant · Mark ready",
    OFFER: "Rider · Accept offer",
    PICKED_UP: "Rider · Pick up",
    DELIVERED: "Rider · Deliver",
  };
  async function act(a: string) {
    lock(true);
    fail("");
    try {
      if (a === "PAY") await pay(t);
      else if (a === "OFFER")
        await api(rp + "/offers/" + offer + "/accept", t.rider, {});
      else
        await api(
          path + "/status",
          a === "CANCELLED"
            ? t.customer
            : ["READY", "ACCEPTED"].includes(a)
              ? t.shop
              : t.rider,
          { status: a },
        );
      await refresh();
    } catch (e: any) {
      fail(e.message);
      toggle(false);
    } finally {
      lock(false);
    }
  }
  useEffect(() => {
    if (!auto || !action || busy || action === "PAY") return;
    const id = setTimeout(
      () => act(action),
      action === "DELIVERED" ? 30000 : action === "OFFER" ? 500 : 4500,
    );
    return () => clearTimeout(id);
  }, [action, auto, busy, offer]);
  if (!visible) return null;
  return (
    <>
      <small>
        #{t.id.slice(0, 8)} · ₹{t.total}
      </small>
      <h2>
        {s.status?.replace("_", " ") || "Connecting…"}{" "}
        {s.eta_minutes != null && !done ? " · " + s.eta_minutes + " min" : ""}
      </h2>
      <p>{t.title}</p>
      {!done && (
        <>
          <Route trip={t} s={s} />
          <p>🔴 Kitchen　🔵 Rider　⚫ Home</p>
          <label>
            <input
              type="checkbox"
              checked={auto}
              onChange={() => toggle(!auto)}
            />{" "}
            Simulate restaurant and rider
          </label>
          {s.status === "READY" && !s.rider_id && (
            <p>Looking for an available rider…</p>
          )}
          {s.rider_id && s.rider_id !== t.rider.id && (
            <p>Assigned to another rider. Waiting for their updates.</p>
          )}
          {action && (!auto || action === "PAY") && (
            <button
              className="primary"
              disabled={busy}
              onClick={() => act(action)}
            >
              {labels[action]}
            </button>
          )}
          {s.status === "PLACED" && (
            <button disabled={busy} onClick={() => act("CANCELLED")}>
              Cancel order
            </button>
          )}
        </>
      )}
      {error && <p role="alert">{error}</p>}
      <h3>Order support</h3>
      {["Where is my order?", "Why is it late?"].map((question) => (
        <button
          key={question}
          onClick={async () => {
            reply("Checking…");
            try {
              reply(
                (
                  await api("/support/ask", t.customer, {
                    question,
                    order_id: t.id,
                  })
                ).answer,
              );
            } catch (e: any) {
              reply(e.message);
            }
          }}
        >
          {question}
        </button>
      ))}
      <p>{answer}</p>
    </>
  );
}
