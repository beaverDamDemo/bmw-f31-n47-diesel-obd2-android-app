/*
 * "Explain this ride": asks an AI model running on this computer (Ollama, http://127.0.0.1:11434)
 * to explain the numbers from js/facts.js. Nothing is sent to an online AI, and Ollama is only
 * contacted after a click, so other visitors never see a "local network" question.
 */
const RideExplain = (() => {
  const URL_ = "http://127.0.0.1:11434", MODEL_KEY = "ds-ai-model", SUGGESTED = "gemma4:12b";
  const PREFER = [/^gemma4/, /^gemma3/, /^qwen3/, /gemma/];
  const KEEP_TURNS = 3;
  const $ = (id) => document.getElementById(id);

  const RULES = `You explain car data from an OBD adapter to the car's owner, who is a hobbyist.
Rules:
- Use only the numbers in the JSON. Never invent or estimate a value. If something is under "not_recorded" or says "cannot tell", say that plainly.
- The calculations are already done. Quote "change", "result" and averages as given; do not redo them.
- Keep apart what was measured and what is a likely explanation ("probably"). A few samples (under 10) are weak evidence: say so.
- timing_vs_heat compares the same RPM and load. Less advance in hot air fits temperature protection, but does not prove knock: there is no knock sensor value.
- lambda or lambda_v is measured by the sensor; lambda_cmd is only what the engine computer asked for.
- iat is intake air and cac_temp is charge air after the intercooler. Where iat is measured differs per car, so do not call iat intercooler temperature.
- Temperatures and lambda are read every few seconds or less often than RPM, so short changes can be missed.
- Do not diagnose faults or recommend repairs from this alone. Only point out something worth checking.
- Answer in the language of the question. Plain words, short paragraphs or bullets, no tables, under 300 words.`;
  const ENGINE = {
    petrol: "This is a petrol engine: lambda 1 is the normal mixture, below 1 is rich (used at high load for power and to cool the exhaust), and ignition timing is timing_adv.",
    diesel: "This is a diesel: it always runs lean and has no spark, so rich-at-full-throttle and ignition timing do not apply. Look at boost against its target, rail pressure, injection timing (inj_timing), charge air and exhaust temperature.",
    unknown: "It is not known if this is petrol or diesel. Say so if it matters.",
  };
  const FIRST = `Explain this ride. Cover, where there is data: 1) full throttle: how mixture (petrol) or boost and rail pressure (diesel) and timing change with RPM; 2) climbs: how much intake air, charge air, coolant and oil heated up; 3) whether timing changed in hot air; 4) anything unusual. Skip a point in one short sentence if the data is missing.`;

  /** Small, safe Markdown: paragraphs, headings, bullets, **bold**. Only text nodes, never HTML. */
  function render(el, text) {
    const out = document.createDocumentFragment();
    let list = null;
    const inline = (node, s) => s.split(/\*\*(.+?)\*\*/).forEach((p, i) => {
      if (p) node.append(i % 2 ? Object.assign(document.createElement("b"), { textContent: p }) : p);
    });
    for (const raw of text.split("\n")) {
      const line = raw.trim();
      if (!line || /^-{3,}$/.test(line)) { list = null; continue; }
      const li = /^(?:[-*•]|\d+[.)])\s+(.*)$/.exec(line), h = /^#{1,6}\s+(.*)$/.exec(line);
      if (li) {
        if (!list) list = out.appendChild(document.createElement("ul"));
        inline(list.appendChild(document.createElement("li")), li[1]);
      } else {
        list = null;
        inline(out.appendChild(document.createElement(h ? "h3" : "p")), h ? h[1] : line);
      }
    }
    el.replaceChildren(out);
  }

  class View {
    /** getRide() → {ride, i0, i1} of what is shown now (the zoomed part or the whole ride). */
    constructor(getRide) {
      this.getRide = getRide;
      this.turns = [];
      this.models = null;
      $("ai-explain").addEventListener("click", () => this.ask(FIRST, true));
      $("ai-form").addEventListener("submit", (e) => {
        e.preventDefault();
        const q = $("ai-question").value.trim();
        if (q && !this.abort) { $("ai-question").value = ""; this.ask(q, false); }
      });
      $("ai-stop").addEventListener("click", () => this.abort?.abort());
      $("ai-model").addEventListener("change", (e) => localStorage.setItem(MODEL_KEY, e.target.value));
      $("ai-origin").textContent = location.origin;
    }

    /** Another ride: forget the conversation. */
    reset() {
      this.abort?.abort();
      this.turns = [];
      $("ai-log").replaceChildren();
      $("ai-facts-box").hidden = true;
      $("ai-help").hidden = true;
      this.say("");
      this.rangeChanged();
    }

    rangeChanged() {
      const { ride, i0, i1 } = this.getRide();
      $("ai-explain").textContent = i0 === 0 && i1 === ride.n - 1 ? "Explain this ride" : "Explain the selection";
    }

    say(msg, isError = false) {
      const s = $("ai-status");
      s.textContent = msg;
      s.className = isError ? "error" : "dim";
      s.hidden = !msg;
    }

    async connect(signal) {
      let res;
      try { res = await fetch(`${URL_}/api/tags`, { signal }); } catch (e) {
        if (e.name === "AbortError") throw e;
        throw Object.assign(new Error("Can't reach Ollama on this computer."), { help: true });
      }
      if (!res.ok) throw Object.assign(new Error(`Ollama refused this website (${res.status}).`), { help: true });
      this.models = ((await res.json()).models || [])
        // Ollama can also list cloud models; those would send the data to the internet.
        .filter((m) => !m.remote_host && !m.remote_model && !/[:-]cloud$/.test(m.name))
        .filter((m) => !m.capabilities || m.capabilities.includes("completion"));
      if (!this.models.length) throw Object.assign(new Error("Ollama has no local model yet."), { help: true });
      const names = this.models.map((m) => m.name), saved = localStorage.getItem(MODEL_KEY), sel = $("ai-model");
      const pick = names.includes(saved) ? saved
        : PREFER.map((re) => names.find((n) => re.test(n))).find(Boolean) || names[0];
      sel.replaceChildren(...names.map((n) => new Option(n, n)));
      sel.value = pick;
      $("ai-model-row").hidden = false;
    }

    async ask(question, isFirst) {
      if (this.abort) return;
      const ctl = this.abort = new AbortController();
      const { ride, i0, i1 } = this.getRide();
      $("ai-explain").disabled = $("ai-send").disabled = true;
      $("ai-stop").hidden = false;
      $("ai-help").hidden = true;
      let answer = "", box = null, timer = null;
      try {
        this.say("Connecting to Ollama…");
        await this.connect(ctl.signal);
        const facts = RideFacts.of(ride, i0, i1), model = $("ai-model").value;
        $("ai-facts").textContent = JSON.stringify(facts, null, 1);
        $("ai-facts-box").hidden = false;
        if (isFirst) this.turns = [];
        const item = $("ai-log").appendChild(document.createElement("div"));
        item.className = "ai-item";
        item.appendChild(Object.assign(document.createElement("div"), {
          className: "ai-q", textContent: `${isFirst ? "Explain" : question}${facts.part === "whole ride" ? "" : " · selected part"}`,
        }));
        box = item.appendChild(Object.assign(document.createElement("div"), { className: "ai-a" }));

        const t0 = Date.now();
        const wait = () => {
          const s = Math.round((Date.now() - t0) / 1000);
          this.say(`Thinking… ${s} s${s >= 5 ? " (the first answer is slow: the model is being loaded)" : ""}`);
        };
        wait();
        timer = setInterval(wait, 1000);
        const body = {
          model, stream: true, keep_alive: "15m",
          options: { num_ctx: 12288, temperature: 0.2, num_predict: 900 },
          messages: [
            { role: "system", content: `${RULES}\n${ENGINE[facts.engine]}\n\nRide data (JSON):\n${JSON.stringify(facts)}` },
            ...this.turns.slice(-KEEP_TURNS * 2), { role: "user", content: question },
          ],
        };
        if (this.models.find((m) => m.name === model)?.capabilities?.includes("thinking")) body.think = false;
        const res = await fetch(`${URL_}/api/chat`, { method: "POST", signal: ctl.signal, headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
        if (!res.ok) throw new Error((await res.json().catch(() => ({}))).error || `Ollama error ${res.status}`);

        const reader = res.body.getReader(), dec = new TextDecoder();
        let buf = "", finish = "";
        for (;;) {
          const { done, value } = await reader.read();
          buf += done ? dec.decode() + "\n" : dec.decode(value, { stream: true });
          const lines = buf.split("\n");
          buf = lines.pop();
          for (const l of lines) {
            if (!l.trim()) continue;
            const m = JSON.parse(l);
            if (m.error) throw new Error(m.error);
            if (m.message?.content) {
              if (timer) { clearInterval(timer); timer = null; this.say("Writing…"); }
              answer += m.message.content;
              render(box, answer);
            }
            if (m.done) finish = m.done_reason || "stop";
          }
          if (done) break;
        }
        if (!answer.trim()) throw new Error("The model gave no answer. Try again or pick another model.");
        this.turns.push({ role: "user", content: question }, { role: "assistant", content: answer });
        this.say(finish === "length" ? "The answer was cut off at the length limit." : finish ? "" : "The answer ended early.");
      } catch (e) {
        if (box && !answer) box.parentElement.remove();
        if (e.name === "AbortError") this.say(this.abort === ctl && answer ? "Stopped." : "");
        else { this.say(e.message, true); $("ai-help").hidden = !e.help; }
      } finally {
        clearInterval(timer);
        this.abort = null;
        $("ai-explain").disabled = $("ai-send").disabled = false;
        $("ai-stop").hidden = true;
      }
    }
  }

  return { View, render, SUGGESTED };
})();
