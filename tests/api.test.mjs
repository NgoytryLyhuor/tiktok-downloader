import test from "node:test";
import assert from "node:assert/strict";
import resolveHandler from "../api/resolve.js";
import downloadHandler from "../api/download.js";

function makeRes() {
  const out = { statusCode: 200, headers: {}, body: null, ended: false };
  return {
    out,
    setHeader(k, v) { out.headers[k] = v; },
    status(c) { out.statusCode = c; return this; },
    json(b) { out.body = b; return out; },
    send(b) { out.body = b; return out; },
    end() { out.ended = true; return out; },
  };
}

test("resolve rejects missing or non-TikTok URLs with 400", async () => {
  const r1 = makeRes();
  await resolveHandler({ method: "POST", body: { url: "" } }, r1);
  assert.equal(r1.out.statusCode, 400);
  assert.equal(r1.out.body.ok, false);

  const r2 = makeRes();
  await resolveHandler({ method: "POST", body: { url: "https://example.com/video/1" } }, r2);
  assert.equal(r2.out.statusCode, 400);
});

test("resolve accepts tiktokv.com photo carousel and returns all images", async () => {
  const origFetch = globalThis.fetch;
  globalThis.fetch = async () => ({
    ok: true,
    status: 200,
    json: async () => ({
      code: 0,
      data: {
        id: "7713230546045848852",
        title: "Carousel post",
        play: "https://cdn.example/slideshow_music.mp3",
        author: { unique_id: "creator1", nickname: "Creator", avatar: "https://cdn.example/av.jpg" },
        images: ["https://cdn.example/1.jpg", "https://cdn.example/2.jpg"],
      },
    }),
  });
  try {
    const r = makeRes();
    await resolveHandler({ method: "POST", body: { url: "https://www.tiktokv.com/share/video/7713230546045848852/" } }, r);
    assert.equal(r.out.statusCode, 200);
    assert.equal(r.out.body.ok, true);
    assert.equal(r.out.body.quality, "PHOTO");
    assert.deepEqual(r.out.body.images, ["https://cdn.example/1.jpg", "https://cdn.example/2.jpg"]);
    assert.equal(r.out.body.filename, "creator1_7713230546045848852.jpg");
  } finally {
    globalThis.fetch = origFetch;
  }
});

test("resolve retries once on HTTP 429 and succeeds", async () => {
  const origFetch = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async () => {
    calls++;
    if (calls === 1) return { ok: false, status: 429, json: async () => ({}) };
    return {
      ok: true,
      status: 200,
      json: async () => ({
        code: 0,
        data: {
          id: "999",
          hdplay: "https://cdn.example/hd.mp4",
          author: { unique_id: "u1", nickname: "U1" },
        },
      }),
    };
  };
  try {
    const r = makeRes();
    await resolveHandler({ method: "POST", body: { url: "https://www.tiktok.com/@u1/video/999" } }, r);
    assert.equal(calls, 2);
    assert.equal(r.out.statusCode, 200);
    assert.equal(r.out.body.quality, "HD");
  } finally {
    globalThis.fetch = origFetch;
  }
});

test("resolve returns 504 on upstream timeout", async () => {
  const origFetch = globalThis.fetch;
  globalThis.fetch = async () => {
    const err = new Error("Timed out");
    err.name = "TimeoutError";
    throw err;
  };
  try {
    const r = makeRes();
    await resolveHandler({ method: "POST", body: { url: "https://www.tiktok.com/@u1/video/999" } }, r);
    assert.equal(r.out.statusCode, 504);
    assert.equal(r.out.body.ok, false);
  } finally {
    globalThis.fetch = origFetch;
  }
});

test("download blocks missing URLs and private/localhost SSRF targets", async () => {
  for (const badUrl of ["", "ftp://example.com/a.mp4", "http://127.0.0.1/secret", "http://localhost:8080/a", "http://169.254.169.254/latest"]) {
    const r = makeRes();
    await downloadHandler({ method: "GET", query: { url: badUrl } }, r);
    assert.equal(r.out.statusCode, 400, `Expected 400 for ${badUrl}`);
  }
});

test("slow-case: parallel batch isolates 1 stalled 504 link without blocking others", async () => {
  const origFetch = globalThis.fetch;
  globalThis.fetch = async (_url, opts) => {
    const target = opts.body.get("url");
    if (target.includes("dead")) {
      const err = new Error("Upstream stalled");
      err.name = "TimeoutError";
      throw err;
    }
    await new Promise((r) => setTimeout(r, 80));
    const id = target.split("/").pop();
    return {
      ok: true,
      status: 200,
      json: async () => ({
        code: 0,
        data: { id, hdplay: `https://cdn.example/${id}.mp4`, author: { unique_id: "u" } },
      }),
    };
  };
  try {
    const urls = [
      "https://www.tiktokv.com/share/video/101",
      "https://www.tiktokv.com/share/video/dead",
      "https://www.tiktokv.com/share/video/102",
      "https://www.tiktokv.com/share/video/103",
    ];
    const t0 = Date.now();
    const results = await Promise.all(
      urls.map(async (url) => {
        const r = makeRes();
        await resolveHandler({ method: "POST", body: { url } }, r);
        return r.out;
      })
    );
    const elapsed = Date.now() - t0;
    assert.equal(results.filter((r) => r.statusCode === 200).length, 3);
    assert.equal(results.filter((r) => r.statusCode === 504).length, 1);
    assert.ok(elapsed < 1000, `Expected parallel batch < 1000ms, got ${elapsed}ms`);
  } finally {
    globalThis.fetch = origFetch;
  }
});
