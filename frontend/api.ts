export type Actor = { id: string; token: string; role?: string };
export type Point = { lat: number; lng: number };
export type Trip = {
  id: string;
  customer: Actor;
  rider: Actor;
  shop: Actor;
  near: Point;
  to: Point;
  title: string;
  total: number;
};
export async function api(
  path: string,
  a?: Actor,
  data?: unknown,
  headers: Record<string, string> = {},
) {
  const r = await fetch(path === "/demo-pay" ? path : "/api" + path, {
    method: data === undefined ? "GET" : "POST",
    headers: {
      "Content-Type": "application/json",
      ...(a ? { Authorization: "Bearer " + a.token } : {}),
      ...headers,
    },
    body: JSON.stringify(data),
  });
  const result = await r.json().catch(() => null);
  if (!r.ok)
    throw Error(
      result?.error?.message ||
        "Check the backend connection (" + r.status + ")",
    );
  return result;
}
export function pay(t: Trip) {
  return api("/demo-pay", t.customer, {}, { "X-Order": t.id });
}
export function terminal(s: string) {
  return ["CANCELLED", "DELIVERED"].includes(s);
}
export async function stream(
  t: Trip,
  signal: AbortSignal,
  update: (s: any) => void,
) {
  const r = await fetch("/api/orders/" + t.id + "/track", {
    headers: {
      Authorization: "Bearer " + t.customer.token,
      Accept: "text/event-stream",
    },
    signal,
  });
  if (!r.ok || !r.body) throw Error();
  const reader = r.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer = "";
  while (!signal.aborted) {
    const { done, value } = await reader.read();
    if (done) return;
    const lines = (buffer + value).split("\n");
    buffer = lines.pop()!;
    for (const line of lines)
      if (line.startsWith("data:")) update(JSON.parse(line.slice(5)));
  }
}
