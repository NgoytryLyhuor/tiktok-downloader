import { Readable } from "node:stream";

export default async function handler(req, res) {
  res.setHeader("Access-Control-Allow-Origin", "*");
  if (req.method === "OPTIONS") {
    return res.status(200).end();
  }

  const videoUrl = (req.query && req.query.url) || "";
  const rawName = (req.query && req.query.filename) || "tiktok_video.mp4";
  const filename = String(rawName).replace(/[^a-zA-Z0-9._-]/g, "_");

  if (!videoUrl || !/^https?:\/\//i.test(videoUrl)) {
    return res.status(400).send("Missing or invalid video URL.");
  }

  try {
    const upstream = await fetch(videoUrl, {
      headers: {
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36",
        Referer: "https://www.tiktok.com/",
      },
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
