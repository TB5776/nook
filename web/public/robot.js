"use strict";
// Nook's robot, the same pixel art as on the Nook itself (app/src/main/java/app/nook/ui/Robot.kt): 36 by 30
// pixels drawn as rectangles. Moods: idle, waving, listening, thinking, talking, happy, sad, sleeping.

const ROBOT = { w: 36, h: 30, tick: 120 };
const RC = {
  outline: "#1b1814", cream: "#ede5d3", shade: "#c7bca8", orange: "#e8622c", ridge: "#a8401a", shine: "#f39a6b",
  screen: "#15120f", eye: "#f3ebd9", coil: "#8a847a", coilDark: "#4a4641", glove: "#f6f2ea",
};

function robotFrame(mood, t) {
  const out = [];
  const px = (x, y, w, h, c) => out.push([x, y, w, h, c]);
  const coil = (x, from, to) => { for (let y = from; y <= to; y++) px(x, y, 3, 1, (y - from) % 2 === 0 ? RC.coil : RC.coilDark); };
  const glove = (x, y, thumbLeft) => {
    px(x - 1, y - 1, 7, 6, RC.outline); px(thumbLeft ? x - 2 : x + 5, y, 2, 3, RC.outline);
    px(x, y, 5, 4, RC.glove); px(thumbLeft ? x - 1 : x + 5, y + 1, 1, 1, RC.glove);
    px(x, y + 3, 5, 1, RC.shade); px(x + 2, y + 1, 1, 2, RC.shade);
  };
  const b = { idle: (t / 5 | 0) % 2, waving: (t / 5 | 0) % 2, listening: (t / 3 | 0) % 2, talking: (t / 4 | 0) % 2,
    happy: (t / 2 | 0) % 2, sleeping: (t / 12 | 0) % 2 }[mood] ?? 1;
  coil(12, 20 + b, 25); coil(21, 20 + b, 25);
  px(10, 26, 7, 4, RC.outline); px(11, 26, 5, 3, RC.glove); px(11, 28, 5, 1, RC.shade);
  px(20, 26, 7, 4, RC.outline); px(21, 26, 5, 3, RC.glove); px(21, 28, 5, 1, RC.shade);
  coil(4, 11 + b, 18 + b); glove(3, 19 + b, false);
  if (mood === "waving" || (mood === "happy" && (t / 8 | 0) % 3 === 0)) {
    const swing = (t / 2 | 0) % 2;
    coil(29, 7 + b, 11 + b); glove(29 + swing, 2 + b, true);
    if (swing === 0) { px(35, 0, 1, 2, RC.orange); px(35, 4, 1, 1, RC.orange); }
  } else { coil(29, 11 + b, 18 + b); glove(29, 19 + b, true); }
  const spin = mood === "thinking" ? t % 10 : 0;
  px(20, b, 10, 1, RC.outline); px(19, 1 + b, 12, 5, RC.outline); px(20, 1 + b, 10, 4, RC.orange); px(21, 1 + b, 8, 1, RC.shine);
  for (let i = 0; i < 5; i++) px(20 + (i * 2 + spin) % 10, 3 + b, 1, 2, RC.ridge);
  px(8, 5 + b, 20, 15, RC.outline); px(7, 6 + b, 22, 13, RC.outline);
  px(9, 6 + b, 18, 13, RC.cream); px(8, 7 + b, 20, 11, RC.cream);
  px(8, 7 + b, 3, 11, RC.shade); px(12, 7 + b, 4, 1, RC.coilDark);
  px(14, 9 + b, 11, 8, RC.screen); px(13, 10 + b, 13, 6, RC.screen);
  const eyes = (x1, x2, y, w, h) => { px(x1, y + b, w, h, RC.eye); px(x2, y + b, w, h, RC.eye); };
  const blink = ["idle", "waving", "listening", "talking"].includes(mood) && t % 34 >= 32;
  if (blink) eyes(16, 21, 13, 2, 1);
  else if (mood === "listening") eyes(16, 21, 10, 2, 5);
  else if (mood === "thinking") eyes(17, 22, 10, 2, 2);
  else if (mood === "talking") { eyes(16, 21, 11, 2, 3); if ((t * 7) % 5 < 3) px(18, 15 + b, 3, 1, RC.eye); }
  else if (mood === "happy") for (const x of [15, 20]) { px(x, 13 + b, 1, 1, RC.eye); px(x + 1, 12 + b, 2, 1, RC.eye); px(x + 3, 13 + b, 1, 1, RC.eye); }
  else if (mood === "sad") { eyes(16, 21, 12, 2, 2); px(18, 15 + b, 3, 1, RC.eye); px(17, 16 + b, 1, 1, RC.eye); px(21, 16 + b, 1, 1, RC.eye); }
  else if (mood === "sleeping") eyes(15, 20, 13, 3, 1);
  else eyes(16, 21, 11, 2, 4);
  return out;
}

const stillMotion = matchMedia("(prefers-reduced-motion: reduce)");

/**
 * An <svg> of the robot. It moves on its own while it's on the page; [head] crops to the head alone, for small places.
 * A mood can be a list, played in turn, like ["waving", "idle"].
 */
function robot(mood = "idle", { head = false, still = false, label = "" } = {}) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", head ? "7 0 24 21" : `0 0 ${ROBOT.w} ${ROBOT.h}`);
  svg.setAttribute("shape-rendering", "crispEdges");
  svg.setAttribute("class", head ? "robot head" : "robot");
  if (label) { svg.setAttribute("role", "img"); svg.setAttribute("aria-label", label); } else svg.setAttribute("aria-hidden", "true");
  const moods = Array.isArray(mood) ? mood : [mood];
  let t = 0;
  const draw = () => {
    // Each mood in the list but the last plays for about two seconds.
    const now = moods[Math.min(moods.length - 1, Math.floor(t / 16))];
    svg.replaceChildren(...robotFrame(now, t).map(([x, y, w, h, c]) => {
      const r = document.createElementNS(ns, "rect");
      r.setAttribute("x", x); r.setAttribute("y", y); r.setAttribute("width", w); r.setAttribute("height", h); r.setAttribute("fill", c);
      return r;
    }));
  };
  draw();
  if (!still && !stillMotion.matches) {
    const timer = setInterval(() => { if (!svg.isConnected && t > 2) { clearInterval(timer); return; } t++; draw(); }, ROBOT.tick);
  }
  return svg;
}
