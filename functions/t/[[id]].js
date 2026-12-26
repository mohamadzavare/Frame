// لینک کوتاه و تمیز اشتراک اثر: https://frameapp.cv/t/m1003596
// همان صفحه واسط t.html را بدون تغییر نشانی مرورگر سرو می‌کند تا
// عنوان داخل اپ باز شود؛ لینک‌های قدیمی t.html?t=... هم همچنان کار می‌کنند.
export async function onRequestGet({ request, env, params }) {
  const parts = Array.isArray(params.id) ? params.id : [params.id];
  const id = parts.length === 1 ? String(parts[0] || "") : "";
  // مسیر /t بدون شناسه، شکل هدایت‌شده لینک قدیمی t.html?t=... است؛
  // شناسه از کوئری خوانده می‌شود و همان صفحه واسط سرو می‌شود.
  const legacyId = new URL(request.url).searchParams.get("t") || "";
  if (parts.length > 1) return new Response("Not found", { status: 404 });
  if (id && !/^[A-Za-z0-9_-]{1,64}$/.test(id)) {
    return new Response("Not found", { status: 404 });
  }
  if (!id && legacyId && !/^[A-Za-z0-9_-]{1,64}$/.test(legacyId)) {
    return new Response("Not found", { status: 404 });
  }
  if (env?.ASSETS) {
    const asset = await env.ASSETS.fetch(
      new Request(new URL("/t.html", request.url), { headers: request.headers })
    );
    if (asset.ok) {
      const headers = new Headers(asset.headers);
      headers.set("Content-Type", "text/html; charset=utf-8");
      headers.set("Cache-Control", "no-cache");
      return new Response(asset.body, { status: 200, headers });
    }
  }
  return Response.redirect(
    new URL(`/t.html?t=${encodeURIComponent(id || legacyId)}`, request.url).toString(),
    302
  );
}
