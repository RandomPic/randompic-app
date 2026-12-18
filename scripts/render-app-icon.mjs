#!/usr/bin/env node
// Draws the icon of the iOS app and of the Play Store listing from the Android launcher icon
// (issue #54), so that the three stay the same picture: the Android vectors are the only source.
//
//   node scripts/render-app-icon.mjs           draws the PNGs (needs Playwright and its Chromium)
//   node scripts/render-app-icon.mjs --check   checks the PNGs in the repo, without a browser
//
// The PNGs show the 72 dp of the 108 dp adaptive icon that a launcher keeps in view, full bleed:
// iOS and Google Play round the corners themselves. The App Store refuses an icon with an alpha
// channel, so the iOS one is RGB; Google Play asks for a 32-bit PNG, so its one is RGBA, opaque.
// scripts/test-ios.sh runs the check.

import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { createRequire } from "node:module";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { crc32, deflateSync } from "node:zlib";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const drawables = join(root, "androidApp/src/main/res/drawable");
const layers = ["ic_launcher_background.xml", "ic_launcher_foreground.xml"];

export const OUTPUTS = [
  { path: "iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png", size: 1024, alpha: false },
  { path: "store/play/icon-512.png", size: 512, alpha: true },
];

const PNG_SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);

function attributes(tag) {
  const found = {};
  for (const [, name, value] of tag.matchAll(/android:(\w+)="([^"]*)"/g)) found[name] = value;
  return found;
}

/** The SVG elements of one Android vector drawable: its groups and paths, in order. */
export function vectorToSvg(xml) {
  let svg = "";
  for (const [tag] of xml.matchAll(/<group\b[^>]*>|<\/group>|<path\b[^>]*\/>/g)) {
    if (tag === "</group>") {
      svg += "</g>";
    } else if (tag.startsWith("<group")) {
      const a = attributes(tag);
      const px = a.pivotX ?? 0;
      const py = a.pivotY ?? 0;
      svg += `<g transform="translate(${px} ${py}) scale(${a.scaleX ?? 1} ${a.scaleY ?? 1}) translate(${-px} ${-py})">`;
    } else {
      const a = attributes(tag);
      const rule = a.fillType === "evenOdd" ? ' fill-rule="evenodd"' : "";
      svg += `<path fill="${a.fillColor}"${rule} d="${a.pathData}"/>`;
    }
  }
  return svg;
}

export function iconSvg() {
  const body = layers.map((name) => vectorToSvg(readFileSync(join(drawables, name), "utf8"))).join("");
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72">${body}</svg>`;
}

/** A PNG of [rgba] pixels (size x size), with or without its alpha channel. */
export function encodePng(rgba, size, alpha) {
  const channels = alpha ? 4 : 3;
  const rows = Buffer.alloc((size * channels + 1) * size);
  let out = 0;
  for (let y = 0; y < size; y++) {
    rows[out++] = 0; // No filter.
    for (let x = 0; x < size; x++) {
      const i = (y * size + x) * 4;
      for (let c = 0; c < channels; c++) rows[out++] = rgba[i + c];
    }
  }
  const header = Buffer.alloc(13);
  header.writeUInt32BE(size, 0);
  header.writeUInt32BE(size, 4);
  header[8] = 8; // Bits per channel.
  header[9] = alpha ? 6 : 2; // RGBA or RGB.
  return Buffer.concat([
    PNG_SIGNATURE,
    chunk("IHDR", header),
    chunk("IDAT", deflateSync(rows, { level: 9 })),
    chunk("IEND", Buffer.alloc(0)),
  ]);
}

function chunk(type, data) {
  const length = Buffer.alloc(4);
  length.writeUInt32BE(data.length);
  const typed = Buffer.concat([Buffer.from(type, "ascii"), data]);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(typed));
  return Buffer.concat([length, typed, crc]);
}

/** What is wrong with the PNG [bytes] that should be [size] pixels wide, or null. */
export function pngProblem(bytes, size, alpha) {
  if (bytes.length < 33 || !bytes.subarray(0, 8).equals(PNG_SIGNATURE)) return "not a PNG";
  const width = bytes.readUInt32BE(16);
  const height = bytes.readUInt32BE(20);
  if (width !== size || height !== size) return `${width} x ${height} pixels instead of ${size} x ${size}`;
  const colorType = bytes[25];
  if (bytes[24] !== 8) return `${bytes[24]} bits per channel instead of 8`;
  if (alpha && colorType !== 6) return "no alpha channel, where Google Play asks for a 32-bit PNG";
  if (!alpha && colorType !== 2) return "an alpha channel or a palette, which the App Store refuses";
  return null;
}

async function draw() {
  // Through require, which also finds a Playwright installed globally (NODE_PATH).
  const { chromium } = createRequire(import.meta.url)("playwright");
  // sRGB output, so that the colours land exactly (#1E1E2C stays 30, 30, 44).
  const browser = await chromium.launch({ args: ["--force-color-profile=srgb"] });
  try {
    const page = await browser.newPage();
    const svg = iconSvg();
    for (const output of OUTPUTS) {
      const base64 = await page.evaluate(async ({ svg, size }) => {
        const image = new Image();
        image.src = "data:image/svg+xml;base64," + btoa(svg);
        await image.decode();
        const canvas = document.createElement("canvas");
        canvas.width = canvas.height = size;
        const context = canvas.getContext("2d");
        context.drawImage(image, 0, 0, size, size);
        const pixels = context.getImageData(0, 0, size, size).data;
        let text = "";
        for (let i = 0; i < pixels.length; i += 0x8000) {
          text += String.fromCharCode(...pixels.subarray(i, i + 0x8000));
        }
        return btoa(text);
      }, { svg, size: output.size });
      const file = join(root, output.path);
      mkdirSync(dirname(file), { recursive: true });
      writeFileSync(file, encodePng(Buffer.from(base64, "base64"), output.size, output.alpha));
      console.log(`${output.path}: ${output.size} x ${output.size}`);
    }
  } finally {
    await browser.close();
  }
}

function check() {
  const problems = [];
  for (const output of OUTPUTS) {
    let bytes;
    try {
      bytes = readFileSync(join(root, output.path));
    } catch {
      problems.push(`${output.path}: missing (node scripts/render-app-icon.mjs draws it)`);
      continue;
    }
    const problem = pngProblem(bytes, output.size, output.alpha);
    if (problem) problems.push(`${output.path}: ${problem}`);
  }
  const contents = JSON.parse(
    readFileSync(join(root, "iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/Contents.json"), "utf8"),
  );
  const named = contents.images.filter((image) => image.filename === "AppIcon-1024.png" && image.size === "1024x1024");
  if (named.length !== 1) problems.push("AppIcon.appiconset/Contents.json does not name AppIcon-1024.png at 1024x1024");
  if (problems.length) {
    console.error("App icons:\n  " + problems.join("\n  "));
    process.exit(1);
  }
  console.log("App icons: the iOS and Play Store icons have their size and format.");
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  if (process.argv.includes("--check")) check();
  else await draw();
}
