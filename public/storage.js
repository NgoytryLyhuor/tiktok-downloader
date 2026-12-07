const DB_NAME = "tiktok_vault";
const DB_VERSION = 2;
const STORE_NAME = "videos";
const CREATORS_STORE = "creators";
const SEVEN_DAYS_MS = 7 * 24 * 60 * 60 * 1000;

function openDB() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE_NAME)) {
        const store = db.createObjectStore(STORE_NAME, { keyPath: "id" });
        store.createIndex("savedAt", "savedAt", { unique: false });
      }
      // One avatar blob per creator (keyed by @author) instead of on every video.
      if (!db.objectStoreNames.contains(CREATORS_STORE)) {
        db.createObjectStore(CREATORS_STORE, { keyPath: "author" });
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

export async function requestPersistentStorage() {
  if (navigator.storage && navigator.storage.persist) {
    try {
      return await navigator.storage.persist();
    } catch {
      return false;
    }
  }
  return false;
}

export async function getStorageUsage() {
  if (navigator.storage && navigator.storage.estimate) {
    try {
      const { usage = 0, quota = 0 } = await navigator.storage.estimate();
      return { usage, quota };
    } catch {
      return { usage: 0, quota: 0 };
    }
  }
  return { usage: 0, quota: 0 };
}

export async function saveVideo(record) {
  await requestPersistentStorage();
  const db = await openDB();
  // New records keep avatarFile metadata only; the blob lives in the creators store.
  const { avatarBlob, ...video } = record || {};
  const author = video.author || "";
  const hasCreatorAvatar = Boolean(avatarBlob && author);
  return new Promise((resolve, reject) => {
    const tx = db.transaction(
      hasCreatorAvatar ? [STORE_NAME, CREATORS_STORE] : [STORE_NAME],
      "readwrite"
    );
    tx.objectStore(STORE_NAME).put({
      favorite: false,
      deletedAt: null,
      ...video,
      savedAt: video.savedAt || Date.now(),
    });
    if (hasCreatorAvatar) {
      const creators = tx.objectStore(CREATORS_STORE);
      const getReq = creators.get(author);
      getReq.onsuccess = () => {
        const existing = getReq.result;
        if (!existing) {
          creators.put({
            author,
            avatar: video.avatar || "",
            nickname: video.nickname || author,
            avatarFile: video.avatarFile || "",
            avatarBlob,
            updatedAt: Date.now(),
          });
        } else {
          // Write the creator avatar only once; refresh lightweight metadata.
          creators.put({
            ...existing,
            avatar: video.avatar || existing.avatar || "",
            nickname: video.nickname || existing.nickname || author,
            avatarFile: existing.avatarFile || video.avatarFile || "",
          });
        }
      };
    }
    tx.oncomplete = () => resolve(true);
    tx.onerror = () => reject(tx.error);
  });
}

export async function saveCreator(record) {
  if (!record || !record.author) return false;
  await requestPersistentStorage();
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(CREATORS_STORE, "readwrite");
    const store = tx.objectStore(CREATORS_STORE);
    const getReq = store.get(record.author);
    getReq.onsuccess = () => {
      const existing = getReq.result;
      if (existing && existing.avatarBlob && !record.avatarBlob) {
        store.put({ ...existing, ...record, avatarBlob: existing.avatarBlob });
      } else if (existing && existing.avatarBlob && record.avatarBlob) {
        // Keep the first stored avatar; only fill in missing metadata.
        store.put({
          ...existing,
          avatar: record.avatar || existing.avatar || "",
          nickname: record.nickname || existing.nickname || record.author,
          avatarFile: existing.avatarFile || record.avatarFile || "",
        });
      } else {
        store.put({ ...record, updatedAt: Date.now() });
      }
    };
    tx.oncomplete = () => resolve(true);
    tx.onerror = () => reject(tx.error);
  });
}

export async function getCreator(author) {
  if (!author) return null;
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(CREATORS_STORE, "readonly");
    const req = tx.objectStore(CREATORS_STORE).get(author);
    req.onsuccess = () => resolve(req.result || null);
    req.onerror = () => reject(req.error);
  });
}

export async function listCreators() {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(CREATORS_STORE, "readonly");
    const req = tx.objectStore(CREATORS_STORE).getAll();
    req.onsuccess = () => resolve(req.result || []);
    req.onerror = () => reject(req.error);
  });
}

export async function getSavedIdSet() {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readonly");
    const req = tx.objectStore(STORE_NAME).getAll();
    req.onsuccess = () => {
      const activeIds = (req.result || [])
        .filter((it) => !it.deletedAt)
        .map((it) => String(it.id));
      resolve(new Set(activeIds));
    };
    req.onerror = () => reject(req.error);
  });
}

export async function updateVideoMeta(id, patch) {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readwrite");
    const store = tx.objectStore(STORE_NAME);
    const getReq = store.get(id);
    getReq.onsuccess = () => {
      const existing = getReq.result;
      if (!existing) return resolve(false);
      // Never persist avatar blobs on video rows (legacy rows keep their existing blob).
      const { avatarBlob: _avatarBlob, ...safePatch } = patch || {};
      store.put({ ...existing, ...safePatch });
    };
    tx.oncomplete = () => resolve(true);
    tx.onerror = () => reject(tx.error);
  });
}

export async function purgeExpiredTrash() {
  const db = await openDB();
  const cutoff = Date.now() - SEVEN_DAYS_MS;
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readwrite");
    const store = tx.objectStore(STORE_NAME);
    const req = store.getAll();
    req.onsuccess = () => {
      for (const item of req.result || []) {
        if (item.deletedAt && item.deletedAt <= cutoff) {
          store.delete(item.id);
        }
      }
    };
    tx.oncomplete = () => resolve(true);
    tx.onerror = () => reject(tx.error);
  });
}

export async function listVideos() {
  await purgeExpiredTrash();
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readonly");
    const req = tx.objectStore(STORE_NAME).getAll();
    req.onsuccess = () => {
      const items = req.result || [];
      items.sort((a, b) => (b.savedAt || 0) - (a.savedAt || 0));
      resolve(items);
    };
    req.onerror = () => reject(req.error);
  });
}

export async function softDeleteVideo(id) {
  return updateVideoMeta(id, { deletedAt: Date.now() });
}

export async function restoreVideo(id) {
  return updateVideoMeta(id, { deletedAt: null });
}

export async function softDeleteAll() {
  const db = await openDB();
  const now = Date.now();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readwrite");
    const store = tx.objectStore(STORE_NAME);
    const req = store.getAll();
    req.onsuccess = () => {
      for (const item of req.result || []) {
        if (!item.deletedAt) {
          store.put({ ...item, deletedAt: now });
        }
      }
    };
    tx.oncomplete = () => resolve(true);
    tx.onerror = () => reject(tx.error);
  });
}

export async function deleteVideo(id) {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readwrite");
    tx.objectStore(STORE_NAME).delete(id);
    tx.oncomplete = () => resolve(true);
    tx.onerror = () => reject(tx.error);
  });
}

export async function emptyTrash() {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readwrite");
    const store = tx.objectStore(STORE_NAME);
    const req = store.getAll();
    req.onsuccess = () => {
      for (const item of req.result || []) {
        if (item.deletedAt) store.delete(item.id);
      }
    };
    tx.oncomplete = () => resolve(true);
    tx.onerror = () => reject(tx.error);
  });
}
