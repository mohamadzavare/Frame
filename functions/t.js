// لینک‌های قدیمی اشتراک: frameapp.cv/t.html?t=m1003596&n=...&y=...&r=...
// کلودفلر t.html را به /t هدایت می‌کند؛ اینجا همان صفحه واسط سرو می‌شود
// تا لینک‌های قدیمی همچنان اثر را درست باز کنند.
export async function onRequestGet({ request, env }) {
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
  return new Response("Not found", { status: 404 });
}
