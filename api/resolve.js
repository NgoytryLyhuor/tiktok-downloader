export default async function handler(req, res) {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type");

  if (req.method === "OPTIONS") {
    return res.status(200).end();
  }

  const inputUrl =
    req.method === "POST"
      ? (req.body && req.body.url) || ""
      : (req.query && req.query.url) || "";

  const cleanUrl = String(inputUrl).trim();
  if (!cleanUrl || !/tiktok\.com/i.test(cleanUrl)) {
    return res.status(400).json({ ok: false, error: "Please provide a valid TikTok URL." });
  }

  try {
    const apiRes = await fetch("https://www.tikwm.com/api/", {
      method: "POST",
      headers: {
        "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36",
      },
      body: new URLSearchParams({ url: cleanUrl, hd: "1" }),
    });

    const data = await apiRes.json();
    if (!data || data.code !== 0 || !data.data) {
      return res.status(404).json({
        ok: false,
        error: (data && data.msg) || "Could not resolve this TikTok video.",
      });
    }

    const d = data.data;
    const hdUrl = d.hdplay || "";
    const sdUrl = d.play || d.wmplay || "";
    const videoUrl = hdUrl || sdUrl;
    if (!videoUrl) {
      return res.status(404).json({ ok: false, error: "No downloadable video stream found." });
    }

    const author = (d.author && (d.author.unique_id || d.author.nickname)) || "tiktok";
    const nickname = (d.author && d.author.nickname) || author;
    const avatar = (d.author && d.author.avatar) || "";
    const safeAuthor = author.replace(/[^a-zA-Z0-9._-]/g, "_");
    const videoId = String(d.id || Date.now());
    const filename = `${safeAuthor}_${videoId}.mp4`;

    return res.status(200).json({
      ok: true,
      id: videoId,
      title: d.title || "TikTok Video",
      author: `@${author}`,
      nickname,
      avatar,
      cover: d.cover || d.origin_cover || "",
      duration: d.duration || 0,
      quality: hdUrl ? "HD" : "SD",
      size: d.hd_size || d.size || 0,
      hdSize: d.hd_size || 0,
      sdSize: d.size || 0,
      videoUrl,
      hdUrl: hdUrl || videoUrl,
      sdUrl: sdUrl || videoUrl,
      filename,
      sourceUrl: cleanUrl,
    });
  } catch (err) {
    return res.status(500).json({
      ok: false,
      error: err && err.message ? err.message : "Failed to resolve video.",
    });
  }
}
