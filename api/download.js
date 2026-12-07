import { Readable } from "node:stream";

function isSafeUpstreamUrl(rawUrl) {
  try {
    const u = new URL(String(rawUrl || ""));
    if (u.protocol !== "https:" && u.protocol !== "http:") return false;
    const host = u.hostname.toLowerCase();
    if (
      host === "localhost" ||
      host.endsWith(".local") ||
      host === "::1" ||
      /^127\./.test(host) ||
      /^10\./.test(host) ||
      /^192\.168\./.test(host) ||
      /^169\.254\./.test(host) ||
      /^172\.(1[6-9]|2\d|3[01])\./.test(host)
    ) {
      return false;
    }
    return true;
  } catch {
    return false;
  }
}

export default async function handler(req, res) {
  res.setHeader("Access-Control-Allow-Origin", "*");
  if (req.method === "OPTIONS") {
    return res.status(200).end();
  }

  const videoUrl = (req.query && req.query.url) || "";
  const rawName = (req.query && req.query.filename) || "tiktok_video.mp4";
  const filename = String(rawName).replace(/[^a-zA-Z0-9._-]/g, "_");

  if (!isSafeUpstreamUrl(videoUrl)) {
    return res.status(400).send("Missing or invalid video URL.");
  }

  try {
    const upstream = await fetch(videoUrl, {
      headers: {
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36",
        Referer: "https://www.tiktok.com/",
      },
      signal: AbortSignal.timeout(30000),
    });

    if (!upstream.ok || !upstream.body) {
      return res.status(502).send(`Upstream error: ${upstream.status}`);
    }

    res.setHeader("Content-Type", upstream.headers.get("content-type") || "video/mp4");
    const len = upstream.headers.get("content-length");
    if (len) res.setHeader("Content-Length", len);
    res.setHeader("Content-Disposition", `attachment; filename="${filename}"`);

    const nodeStream = Readable.fromWeb(upstream.body);
    nodeStream.pipe(res);
  } catch (err) {
    return res.status(500).send(err && err.message ? err.message : "Download failed.");
  }
}
