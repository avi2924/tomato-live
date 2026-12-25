import { useState, useEffect } from "react";
import { createRoot } from "react-dom/client";
import {
  ArrowRight,
  ShoppingBag,
  UserRound,
  MapPin,
  ReceiptText,
  ChevronDown,
  Search,
  Star,
  Plus,
  Minus,
  X,
  Clock3,
  LayoutGrid,
  Pizza,
  Salad,
  IceCreamCone,
  Martini,
  Sandwich,
  Utensils,
} from "lucide-react";
import "@fontsource-variable/dm-sans";
import "./style.css";
import { Actor, api, Trip, pay } from "./api";
import { Tracking } from "./Tracking";
import photos from "./photos.json";
const menu = [
  ["Classic Cheeseburger", "Burgers", 249, 9, "4.8", "20–25"],
  ["Margherita Pizza", "Pizza", 349, 10, "4.9", "25–30"],
  ["Harvest Power Bowl", "Healthy", 289, 3, "4.7", "15–20"],
  ["Garlic Prawn Pasta", "Pasta", 329, 7, "4.8", "20–25"],
  ["Pesto Farfalle", "Pasta", 259, 0, "4.6", "25–30"],
  ["Glazed Donut Stack", "Desserts", 179, 5, "4.9", "15–20"],
  ["Smoky BBQ Burger", "Burgers", 299, 4, "4.7", "20–25"],
  ["Berry Coolers", "Drinks", 199, 6, "4.8", "10–15"],
  ["Garden Fresh Pizza", "Pizza", 359, 8, "4.7", "25–30"],
  ["Rainbow Salad", "Healthy", 229, 1, "4.6", "15–20"],
  ["Sunshine Pizza", "Pizza", 319, 11, "4.8", "20–25"],
  ["Double Cheese Pizza", "Pizza", 399, 2, "4.9", "25–30"],
] as const;
const categories = [
  "All",
  "Burgers",
  "Pizza",
  "Healthy",
  "Pasta",
  "Desserts",
  "Drinks",
];
const icons = [
  LayoutGrid,
  Sandwich,
  Pizza,
  Salad,
  Utensils,
  IceCreamCone,
  Martini,
];
const places = ["Indiranagar", "Koramangala", "MG Road"];
const coords = [
  [12.9784, 77.6408],
  [12.9352, 77.6245],
  [12.975, 77.606],
];
function useSaved<T>(key: string, initial: T) {
  const [value, set] = useState<T>(
    () => JSON.parse(sessionStorage.getItem(key) ?? "null") ?? initial,
  );
  useEffect(() => sessionStorage.setItem(key, JSON.stringify(value)), [value]);
  return [value, set] as const;
}
function App() {
  const [panel, open] = useState(""),
    [cat, filter] = useState("All"),
    [q, search] = useState("");
  const [place, locate] = useSaved("place", 0),
    [cart, change] = useSaved<Record<number, number>>("cart", {});
  const [user, login] = useSaved<Actor | null>("account", null);
  const [history, save] = useSaved<Trip[]>("history", []),
    [active, run] = useSaved("active", "");
  const [pending, stage] = useSaved<any>("pending", null);
  const [error, fail] = useState(""),
    [busy, lock] = useState(false),
    [counts, stats] = useState<any[]>([]);
  function view(name: string) {
    fail("");
    open(name);
  }
  useEffect(() => {
    document.body.style.overflow = panel ? "hidden" : "";
    function esc(e: KeyboardEvent) {
      if (e.key === "Escape" && !busy) view("");
    }
    window.addEventListener("keydown", esc);
    return () => window.removeEventListener("keydown", esc);
  }, [panel, busy]);
  const items = menu.flatMap(([name, , price], i) =>
    cart[i] ? [{ name, price, quantity: cart[i] }] : [],
  );
  const total = items.reduce((a, b) => a + b.quantity * b.price, 0);
  const count = items.reduce((a, b) => a + b.quantity, 0);
  function qty(i: number) {
    const n = cart[i] || 0;
    const adjust = (d: number) => {
      stage(null);
      change({ ...cart, [i]: n + d });
    };
    return (
      <div className="qty">
        {n > 0 && (
          <>
            <button disabled={busy} aria-label="Remove one" onClick={() => adjust(-1)}>
              <Minus />
            </button>
            {n}
          </>
        )}
        <button
          disabled={busy || n >= 99}
          aria-label={"Add " + menu[i][0]}
          onClick={() => adjust(1)}
        >
          <Plus />
        </button>
      </div>
    );
  }
  async function checkout() {
    if (active) return view(active);
    lock(true);
    fail("");
    try {
      let draft = pending;
      if (!draft) {
        const [lat, lng] = coords[place],
          near = { lat, lng },
          to = { lat: lat + 0.009, lng: lng + 0.016 };
        const actors = await api("/eval/actors", undefined, {
          riders: 1,
          customers: 1,
          restaurants: 1,
          rider_capacity: 2,
          near,
        });
        draft = {
          key: crypto.randomUUID(),
          shop: actors.restaurants[0],
          customer: user || actors.customers[0],
          rider: actors.riders[0],
          near,
          to,
        };
        stage(draft);
      }
      const o = await api(
        "/orders",
        draft.customer,
        { restaurant_id: draft.shop.id, delivery: draft.to, items },
        { "Idempotency-Key": draft.key },
      );
      const trip = {
        ...draft,
        id: o.id,
        total: o.total,
        title: items.map((i) => i.quantity + " × " + i.name).join(", "),
      };
      save([trip, ...history]);
      run(o.id);
      change({});
      stage(null);
      await pay(trip).catch((e) => fail(e.message));
      open(o.id);
    } catch (e: any) {
      fail(e.message);
    } finally {
      lock(false);
    }
  }
  const titles: Record<string, string> = {
    Cart: "Your cart",
    Orders: "My orders",
    Location: "Deliver to",
    Account: "Account",
    Register: "Create account",
  };
  return (
    <>
      <header>
        <nav>
          <button
            className="brand"
            onClick={() => {
              filter("All");
              search("");
              window.scrollTo(0, 0);
            }}
          >
            <svg width="39" height="39" viewBox="0 0 40 40">
              <path fill="#ed342c" d="M20 10C-6 1 -2 38 20 38S46 1 20 10" />
              <path
                fill="#299452"
                d="M19 9Q14 2 7 6L15 11 10 16 20 13 29 16 25 10 33 6Q25 4 22 8L24 1 20 1Z"
              />
              <path
                stroke="white"
                strokeWidth="3"
                strokeLinecap="round"
                fill="none"
                d="M8 18Q6 23 10 27"
              />
            </svg>
            Tomato<span>Live</span>
          </button>
          <button className="place" onClick={() => view("Location")}>
            <MapPin color="#ed342c" />
            {places[place]}, Bengaluru
            <ChevronDown size={15} />
          </button>
          <div className="space" />
          <button onClick={() => view("Orders")}>
            <ReceiptText />
            <span className="wide">Orders</span>
            {active && <i />}
          </button>
          <button className="red" onClick={() => view("Cart")}>
            <ShoppingBag />
            Cart <b>{count}</b>
          </button>
          <button
            className="avatar"
            aria-label="Account"
            onClick={() => view("Account")}
          >
            <UserRound />
          </button>
        </nav>
      </header>
      <main>
        <section className="hero">
          <div className="tag">
            <i /> TOMATO LIVE KITCHEN
          </div>
          <h1>
            Good food.
            <br />
            Delivered fast.
          </h1>
          <p>Freshly made favourites, tracked all the way.</p>
          <button
            className="red"
            onClick={() =>
              document
                .querySelector("#menu")
                ?.scrollIntoView({ behavior: "smooth" })
            }
          >
            Explore menu <ArrowRight />
          </button>
        </section>
        <section id="menu">
          <div className="row">
            <h2>Explore the menu</h2>
            <div className="search">
              <Search />
              <input
                type="search"
                placeholder="Search for a dish"
                value={q}
                onChange={(e) => search(e.target.value)}
              />
            </div>
          </div>
          <div className="cats">
            {categories.map((name, i) => {
              const Icon = icons[i];
              return (
                <button
                  key={name}
                  className={cat === name ? "red" : ""}
                  onClick={() => filter(name)}
                >
                  <Icon />
                  {name}
                </button>
              );
            })}
          </div>
          <div className="grid">
            {menu.map(
              ([name, type, price, pic, rating, time], i) =>
                (cat === "All" || cat === type) &&
                name.toLowerCase().includes(q.trim().toLowerCase()) && (
                  <article key={name}>
                    <div className="photo">
                      <img src={photos[pic]} alt={name} />
                      <small>
                        <Star fill="#ffa91c" color="#ffa91c" size={14} />
                        {rating}
                      </small>
                    </div>
                    <div className="info">
                      <h3>{name}</h3>
                      <small>
                        <Clock3 size={15} />
                        {time} min　·　{type}
                      </small>
                      <div className="row">
                        <strong>₹{price}</strong>
                        {qty(i)}
                      </div>
                    </div>
                  </article>
                ),
            )}
          </div>
          <footer>
            Tomato Live · Demo menu and delivery estimates · Bengaluru
          </footer>
        </section>
      </main>
      {panel && <div className="shade" onClick={() => !busy && view("")} />}
      <aside
        hidden={!panel}
        role="dialog"
        aria-label={titles[panel] || "Live tracking"}
      >
        <div className="row">
          <h2>{titles[panel] || "Live tracking"}</h2>
          <button disabled={busy} aria-label="Close" onClick={() => view("")}>
            <X />
          </button>
        </div>
        {panel === "Location" &&
          places.map((p, i) => (
            <button
              key={p}
              onClick={() => {
                locate(i);
                stage(null);
                view("");
              }}
            >
              {p}, Bengaluru
            </button>
          ))}
        {panel === "Cart" &&
          (count ? (
            <>
              <p>Demo delivery to {places[place]}</p>
              {menu.map(([name, , price, pic], i) =>
                cart[i] ? (
                  <div className="line" key={name}>
                    <img src={photos[pic]} />
                    <div>
                      {name}
                      <br />₹{price * cart[i]}
                    </div>
                    {qty(i)}
                  </div>
                ) : null,
              )}
              <h3>Total ₹{total}</h3>
              <p>Test payment only. No money will be charged.</p>
              <button
                className="primary"
                disabled={busy || user?.role === "ADMIN"}
                onClick={checkout}
              >
                {busy
                  ? "Submitting…"
                  : active
                    ? "Track current order"
                    : "Place demo order"}
              </button>
            </>
          ) : (
            <p>Your cart is empty.</p>
          ))}
        {panel === "Orders" && (
          <>
            <p>Orders from this browser tab</p>
            {history.map((t) => (
              <button className="line" key={t.id} onClick={() => view(t.id)}>
                {t.id === active ? "● " : ""}
                {t.title} · ₹{t.total}
              </button>
            ))}
          </>
        )}
        {["Account", "Register"].includes(panel) &&
          (user ? (
            <>
              <p>{user.role}</p>
              {counts.map((c) => (
                <p key={c.role}>
                  {c.role} · {c.total}
                </p>
              ))}
              <button
                disabled={!!active}
                onClick={() => {
                  login(null);
                  stats([]);
                  save([]);
                  stage(null);
                  view("");
                }}
              >
                Sign out and clear history
              </button>
            </>
          ) : (
            <>
              <p>
                Guest checkout is available. Signing in starts a new order
                history.
              </p>
              {active ? (
                <button onClick={() => view(active)}>
                  Finish current order first
                </button>
              ) : (
                <form
                  onSubmit={async (e) => {
                    e.preventDefault();
                    lock(true);
                    try {
                      const a = await api(
                        "/auth/" +
                          (panel === "Register" ? "register" : "login"),
                        undefined,
                        Object.fromEntries(new FormData(e.currentTarget)),
                      );
                      if (a.role === "ADMIN")
                        stats(await api("/admin/counts", a));
                      else if (a.role !== "CUSTOMER")
                        throw Error("Sign in with a customer account.");
                      login(a);
                      save([]);
                      stage(null);
                      view("Account");
                    } catch (e: any) {
                      fail(e.message);
                    } finally {
                      lock(false);
                    }
                  }}
                >
                  <input
                    name="email"
                    type="email"
                    required
                    placeholder="Email"
                  />
                  <input
                    name="password"
                    type="password"
                    required
                    minLength={8}
                    placeholder="Password (8+ characters)"
                  />
                  <button disabled={busy} className="primary">
                    {panel === "Register" ? "Register" : "Sign in"}
                  </button>
                  <button
                    type="button"
                    onClick={() =>
                      view(panel === "Register" ? "Account" : "Register")
                    }
                  >
                    {panel === "Register" ? "Back to login" : "Create account"}
                  </button>
                </form>
              )}
            </>
          ))}
        {history
          .filter((t) => t.id === active || panel === t.id)
          .map((t) => (
            <Tracking
              key={t.id}
              trip={t}
              visible={panel === t.id}
              finish={() => {
                if (active === t.id) run("");
              }}
            />
          ))}
        {error && <p role="alert">{error}</p>}
      </aside>
    </>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
