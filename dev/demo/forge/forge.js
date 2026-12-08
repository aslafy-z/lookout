// The mock forge of the Lookout demo: the repository the demo's Argo CD apps name, with the
// pull request that broke the app `media` and the revert of it. It talks to its own server
// only (serve.py), which keeps what was reverted and merged until it is told to forget, and is
// told where the page drew what can be tapped, for the film that taps it.

// The commits the demo's app `media` synced: #86 and #87 of its history (assets/demo/cluster.json).
const GOOD = "77d02b1aa5c3e9f0011223344be1a7f0c2d9e1aa";
const BAD = "4be1a7f0c2d9e1aa77d02b1aa5c3e9f001122334";
// The commit of the revert, which the story day syncs as #88 (demo/DemoStory.kt).
const REVERT = "e17c3a9d5b0f4c2a8e6d1f3b7a9c5e0d2f4b6a81";

const REPO = "/homelab/gitops";
const CHANGE = "media: switch immich-machine-learning to the -cuda image";
const FILE = "apps/media/immich-machine-learning.yaml";
const BEFORE = "ghcr.io/immich-app/immich-machine-learning:v2.3.1";
const AFTER = BEFORE + "-cuda";

// "none": the pull request stands; "open": its revert is proposed; "merged": the revert is on main.
let reverted = "none";
const revert = () => reverted;

function set(state) {
  reverted = state;
  return fetch("/state", { method: "POST", body: state });
}
const short = (sha) => sha.slice(0, 7);
const escaped = (text) => text.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);

// One page at a time, without a trail: Back leaves the forge.
function go(path) {
  history.replaceState(null, "", path);
  draw();
  scrollTo(0, 0);
}

function tabs(here) {
  const tab = (name, path) => `<a href="${path}" class="${name === here ? "here" : ""}">${name}</a>`;
  return `<h1><span class="owner">homelab /</span> gitops</h1><nav class="tabs">${tab("Code", REPO)}${tab("Pull requests", REPO + "/pulls")}</nav>`;
}

function pulls() {
  const list = [{ number: 12, title: CHANGE, state: "merged", by: "admin" }];
  if (revert() !== "none") list.unshift({ number: 13, title: `Revert "${CHANGE}"`, state: revert(), by: "you" });
  return list;
}

function head() {
  return revert() === "merged" ? { sha: REVERT, title: `Revert "${CHANGE}" (#13)` } : { sha: BAD, title: `${CHANGE} (#12)` };
}

function code() {
  const h = head();
  const commits = [h, ...(h.sha === REVERT ? [{ sha: BAD, title: `${CHANGE} (#12)` }] : []), { sha: GOOD, title: "home: mosquitto 2.0.22 (#11)" }];
  const rows = commits.map((c) => `<a class="row" href="${REPO}/pulls/${c.title.match(/#(\d+)\)$/)[1]}"><div class="title">${escaped(c.title)}</div><div class="meta"><span class="sha">${short(c.sha)}</span> on main</div></a>`);
  return `${tabs("Code")}<p class="head meta">main is at <span class="sha">${short(h.sha)}</span></p><div class="card">${rows.join("")}</div>`;
}

function listed() {
  const rows = pulls().map((p) => `<a class="row" href="${REPO}/pulls/${p.number}"><div class="title">${escaped(p.title)} <span class="number">#${p.number}</span></div><div class="meta"><span class="state ${p.state}">${p.state === "merged" ? "Merged" : "Open"}</span> by ${p.by}</div></a>`);
  return `${tabs("Pull requests")}<div class="card">${rows.join("")}</div>`;
}

function diff(from, to) {
  return `<div class="card"><div class="file">${FILE}</div><pre><span>      containers:</span><span>        - name: immich-machine-learning</span><span class="minus">-         image: ${from}</span><span class="plus">+         image: ${to}</span></pre></div>`;
}

function pull(number) {
  if (number === 12) {
    const action = revert() === "none" ? `<button id="revert">Revert</button>` : `<a href="${REPO}/pulls/13">Reverted in #13</a>`;
    return `${tabs("Pull requests")}<h2>${escaped(CHANGE)} <span class="number">#12</span></h2>
      <div class="actions"><span class="state merged">Merged</span><span class="meta">admin merged <span class="sha">${short(BAD)}</span> into main</span></div>
      ${diff(BEFORE, AFTER)}<div class="actions">${action}</div>`;
  }
  if (number === 13 && revert() !== "none") {
    const merged = revert() === "merged";
    const state = merged ? `<span class="state merged">Merged</span><span class="meta">you merged <span class="sha">${short(REVERT)}</span> into main</span>` : `<span class="state open">Open</span><span class="meta">you want to merge 1 commit into main</span>`;
    const action = merged ? `<span class="meta">main is at <span class="sha">${short(REVERT)}</span></span>` : `<button id="merge" class="go">Merge</button>`;
    return `${tabs("Pull requests")}<h2>Revert "${escaped(CHANGE)}" <span class="number">#13</span></h2>
      <div class="actions">${state}</div><p class="meta">Reverts #12.</p>${diff(AFTER, BEFORE)}<div class="actions">${action}</div>`;
  }
  return `${tabs("Pull requests")}<p>No such pull request.</p>`;
}

function draw() {
  const path = location.pathname.replace(/\/+$/, "").replace(/\.git$/, "");
  const one = path.match(/\/pulls\/(\d+)$/);
  document.getElementById("page").innerHTML = one ? pull(Number(one[1])) : path.endsWith("/pulls") ? listed() : code();
  // Once laid out: where each thing to tap is, in CSS pixels of the viewport, whose height says where the page starts on the screen.
  requestAnimationFrame(() => {
    const marks = {};
    document.querySelectorAll("button, a.row").forEach((el) => {
      const r = el.getBoundingClientRect();
      marks[el.id || el.getAttribute("href")] = [r.left, r.top, r.right, r.bottom];
    });
    fetch("/where", { method: "POST", body: JSON.stringify({ path, state: reverted, ratio: devicePixelRatio, height: innerHeight, marks }) });
  });
}

document.addEventListener("click", (event) => {
  const link = event.target.closest("a");
  if (link) {
    event.preventDefault();
    go(link.getAttribute("href"));
  } else if (event.target.id === "revert") {
    set("open");
    go(REPO + "/pulls/13");
  } else if (event.target.id === "merge") {
    set("merged");
    draw();
  }
});

fetch("/state")
  .then((answer) => answer.text())
  .then((state) => {
    reverted = state;
    draw();
  });
