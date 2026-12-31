/*
 * "Open from Google Drive": sign in with Google (scope drive.file), then
 *   1) list the ride CSVs this site may already see (rides the app uploaded, if Google shares
 *      access between the app and the site, plus any ride picked here before), newest first;
 *   2) "Browse Google Drive…" opens Google's file picker for anything else. Picking a file
 *      gives this site access to it, so it shows up in the list next time.
 * The file is downloaded straight from Google into this tab; it is never sent anywhere else.
 */
(() => {
  const cfg = window.DRIVE_CONFIG || {};
  const configured = cfg.clientId && cfg.apiKey && cfg.appId;
  const SCOPE = "https://www.googleapis.com/auth/drive.file";
  const $ = (id) => document.getElementById(id);
  const box = $("drive"), btn = $("drive-open"), list = $("drive-list"), browse = $("drive-browse"), msg = $("drive-msg");
  if (!configured || !box) return;
  box.hidden = false;

  let token = null, tokenExpires = 0, tokenClient = null, googleReady = false;

  const all = document.getElementById("drive-all");
  const MAX_TOGETHER = 40; // about 1 MB each

  function say(text, isError = false) {
    msg.textContent = text;
    msg.className = isError ? "error" : "fine";
    msg.hidden = !text;
  }

  function loadScript(src) {
    return new Promise((resolve, reject) => {
      if (document.querySelector(`script[src="${src}"]`)) return resolve();
      const s = document.createElement("script");
      s.src = src; s.async = true;
      s.onload = resolve;
      s.onerror = () => reject(new Error(`Could not load ${src}`));
      document.head.appendChild(s);
    });
  }

  async function loadGoogle() {
    await Promise.all([loadScript("https://accounts.google.com/gsi/client"), loadScript("https://apis.google.com/js/api.js")]);
    await new Promise((resolve) => gapi.load("picker", resolve));
  }

  /** Access token for drive.file; shows Google's account/consent popup when needed. */
  function getToken() {
    if (token && Date.now() < tokenExpires - 60_000) return Promise.resolve(token);
    return new Promise((resolve, reject) => {
      tokenClient = google.accounts.oauth2.initTokenClient({
        client_id: cfg.clientId,
        scope: SCOPE,
        callback: (resp) => {
          if (resp.error) return reject(new Error(`Google sign-in failed: ${resp.error}`));
          if (!google.accounts.oauth2.hasGrantedAllScopes(resp, SCOPE)) return reject(new Error("Drive access was not allowed."));
          token = resp.access_token;
          tokenExpires = Date.now() + Number(resp.expires_in || 3600) * 1000;
          resolve(token);
        },
        error_callback: (e) => reject(new Error(e.type === "popup_closed" ? "Sign-in window was closed." : `Google sign-in error: ${e.type || e}`)),
      });
      tokenClient.requestAccessToken({ prompt: token ? "" : undefined });
    });
  }

  async function drive(url) {
    const res = await fetch(url, { headers: { Authorization: `Bearer ${token}` } });
    if (!res.ok) {
      const body = await res.json().catch(() => ({}));
      throw new Error(`Google Drive: ${body.error?.message || res.statusText} (${res.status})`);
    }
    return res;
  }

  /** Ride CSVs this site can see, newest first. */
  async function listRides() {
    const q = encodeURIComponent("name contains 'ride_' and mimeType = 'text/csv' and trashed = false");
    const fields = encodeURIComponent("files(id,name,createdTime,size)");
    const res = await drive(`https://www.googleapis.com/drive/v3/files?q=${q}&fields=${fields}&orderBy=createdTime%20desc&pageSize=100`);
    return (await res.json()).files || [];
  }

  async function download(id) {
    await getToken();
    return (await drive(`https://www.googleapis.com/drive/v3/files/${encodeURIComponent(id)}?alt=media`)).text();
  }

  /** The newest rides together in the logbook. */
  async function openAll(files) {
    all.disabled = true;
    try {
      await getToken();
      say("");
      await window.DieselScopeViewer.loadMany(files.map((f) => ({ name: f.name, load: () => download(f.id) })), false);
    } catch (e) { say(e.message, true); } finally { all.disabled = false; }
  }

  async function openFile(id, name) {
    say(`Downloading ${name}…`);
    try {
      const text = await download(id);
      say("");
      window.DieselScopeViewer.loadText(text, name);
    } catch (e) { say(e.message, true); }
  }

  /** "ride_2026-11-28_17-05_12_diesel-turbo.csv" → "28.11.2026 17:05 · ride 12 · diesel turbo" (older files: no type) */
  function rideLabel(name) {
    const m = /^ride_(\d{4})-(\d{2})-(\d{2})_(\d{2})-(\d{2})_(\d+)(?:_([a-z-]+))?/.exec(name);
    return m ? `${+m[3]}.${+m[2]}.${m[1]}  ${m[4]}:${m[5]}  ·  ride ${m[6]}${m[7] ? `  ·  ${m[7].replace("-", " ")}` : ""}` : name;
  }

  function showList(files) {
    list.replaceChildren(...files.map((f) => {
      const li = document.createElement("li");
      const b = li.appendChild(document.createElement("button"));
      b.type = "button";
      b.className = "drive-item";
      b.textContent = rideLabel(f.name);
      if (f.size) {
        const s = b.appendChild(document.createElement("span"));
        s.className = "dim";
        s.textContent = ` ${(f.size / 1048576).toFixed(1)} MB`;
      }
      b.addEventListener("click", () => openFile(f.id, f.name));
      return li;
    }));
    list.hidden = files.length === 0;
    const newest = files.slice(0, MAX_TOGETHER);
    all.hidden = files.length < 2;
    all.textContent = files.length > MAX_TOGETHER ? `Compare the newest ${MAX_TOGETHER} rides` : `Compare all ${files.length} rides`;
    all.onclick = () => openAll(newest);
    browse.hidden = false;
  }

  function openPicker() {
    const view = new google.picker.DocsView(google.picker.ViewId.DOCS)
      .setMimeTypes("text/csv")
      .setMode(google.picker.DocsViewMode.LIST);
    new google.picker.PickerBuilder()
      .setAppId(cfg.appId)
      .setDeveloperKey(cfg.apiKey)
      .setOAuthToken(token)
      .addView(view)
      .enableFeature(google.picker.Feature.MULTISELECT_ENABLED)
      .setTitle("Choose one or more rides (folder “DieselScope rides”)")
      .setCallback((data) => {
        if (data.action !== google.picker.Action.PICKED) return;
        // Picking a file also lets this site see it from now on, so it is in the list next time.
        const docs = data.docs;
        if (docs.length === 1) openFile(docs[0].id, docs[0].name);
        else openAll(docs.slice(0, MAX_TOGETHER));
      })
      .build()
      .setVisible(true);
  }

  // Load Google's scripts right away: the sign-in popup must open directly from the click,
  // otherwise the browser blocks it.
  const ready = loadGoogle().then(() => { googleReady = true; });
  ready.catch(() => {});

  btn.addEventListener("click", async () => {
    say("Connecting to Google…");
    try {
      if (!googleReady) await ready;
      await getToken();
      const files = await listRides();
      showList(files);
      if (files.length > 1) say(`${files.length} rides found in your Drive. Pick one, or compare them together.`);
      else if (files.length) say("This website can see only 1 ride in your Drive so far. To add others, click “Choose several rides…” and tick them.");
      else { say(""); openPicker(); } // Nothing visible yet: let the user pick a ride.
    } catch (e) { say(e.message, true); }
  });

  browse.addEventListener("click", async () => {
    try { await getToken(); openPicker(); } catch (e) { say(e.message, true); }
  });
})();
