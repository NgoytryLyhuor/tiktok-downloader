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
  if (!cleanUrl || !/tiktokv?\.com/i.test(cleanUrl)) {
    return res.status(400).json({ ok: false, error: "Please provide a valid TikTok URL." });
  }

  try {
    let apiRes;
    for (let attempt = 0; attempt < 2; attempt++) {
      apiRes = await fetch("https://www.tikwm.com/api/", {
        method: "POST",
        headers: {
          "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
          "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36",
        },
        body: new URLSearchParams({ url: cleanUrl, hd: "1" }),
        signal: AbortSignal.timeout(12000),
      });
      if (apiRes.ok || (apiRes.status !== 429 && apiRes.status < 500) || attempt === 1) break;
      await new Promise((r) => setTimeout(r, 700));
    }

    if (!apiRes.ok) {
      return res.status(502).json({
        ok: false,
        error: `Upstream resolver error (HTTP ${apiRes.status}).`,
      });
    }

    const data = await apiRes.json();
    if (!data || data.code !== 0 || !data.data) {
      return res.status(404).json({
        ok: false,
        error: (data && data.msg) || "Could not resolve this TikTok video.",
      });
    }

    const d = data.data;
    const rawImages = Array.isArray(d.images)
      ? d.images
      : Array.isArray(d.image_urls)
        ? d.image_urls
        : Array.isArray(d.photos)
          ? d.photos
          : [];
    const images = rawImages
      .map((img) => {
        if (typeof img === "string") return img;
        if (img && typeof img === "object") {
          const list = Array.isArray(img.url_list) ? img.url_list : [];
          return img.url || list[0] || "";
        }
        return "";
      })
      .filter((url) => /^https?:\/\//i.test(url));

    const hdUrl = d.hdplay || "";
    const plainUrl = d.play || "";
    const wmUrl = d.wmplay || "";
    const sdUrl = plainUrl || wmUrl;
    const videoUrl = images.length > 0 ? "" : (hdUrl || sdUrl);
    // tikwm exposes a watermarked stream only as a last resort — report it honestly.
    const watermarked = !hdUrl && !plainUrl && !!wmUrl;

    const author = (d.author && (d.author.unique_id || d.author.nickname)) || "tiktok";
    const nickname = (d.author && d.author.nickname) || author;
    const avatar = (d.author && d.author.avatar) || "";
    const safeAuthor = author.replace(/[^a-zA-Z0-9._-]/g, "_");
    const videoId = String(d.id || Date.now());

    // TikTok photo/carousel posts often include background MP3 audio in `play`,
    // so check `images.length > 0` first.
    if (images.length > 0 || !videoUrl) {
      if (images.length === 0) {
        return res.status(404).json({ ok: false, error: "No downloadable video or photo images found." });
      }

      return res.status(200).json({
        ok: true,
        id: videoId,
        title: d.title || "TikTok Photo",
        author: `@${author}`,
        nickname,
        avatar,
        cover: d.cover || d.origin_cover || images[0],
        duration: 0,
        quality: "PHOTO",
        size: d.size || 0,
        videoUrl: images[0],
        playUrl: images[0],
        images,
        watermarked: false,
        filename: `${safeAuthor}_${videoId}.jpg`,
        sourceUrl: cleanUrl,
      });
    }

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
      playUrl: videoUrl,
      images: [],
      watermarked,
      hdUrl: hdUrl || videoUrl,
      sdUrl: sdUrl || videoUrl,
      filename,
      sourceUrl: cleanUrl,
    });
  } catch (err) {
    const isTimeout = err && (err.name === "TimeoutError" || err.name === "AbortError");
    return res.status(isTimeout ? 504 : 502).json({
      ok: false,
      error: err && err.message ? err.message : "Failed to resolve video.",
    });
  }
}
