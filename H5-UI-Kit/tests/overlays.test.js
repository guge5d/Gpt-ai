import test from "node:test";
import assert from "node:assert/strict";
import * as kit from "../src/index.js";
import * as overlays from "../src/overlays.js";

test("overlay and motion APIs are exported from the package entry",()=>{
 for(const name of ["notify","toast","banner","modal","dialog","confirm","alertBox","sidebar","drawer","bottomSheet","popover","floatingPanel","floatingWindow","tooltip","animate","revealOnScroll","closeAllLayers","MOTION_NAMES"])assert.ok(name in kit,"missing export "+name);
});
test("legacy aliases share the unified implementations",()=>{
 assert.equal(kit.toast,kit.notify);
 assert.equal(kit.dialog,kit.modal);
 assert.equal(kit.drawer,kit.sidebar);
});
test("motion preset names are unique and include common transitions",()=>{
 assert.equal(new Set(overlays.MOTION_NAMES).size,overlays.MOTION_NAMES.length);
 for(const name of ["fade-in","fade-up","scale-in","slide-left","slide-right","slide-up","slide-down","pulse","shake","float","flip-in"])assert.ok(overlays.MOTION_NAMES.includes(name));
});
test("four style systems are exposed consistently",()=>{
 assert.deepEqual(kit.STYLE_NAMES,["material","liquid","flat","depth"]);
 assert.deepEqual(overlays.OVERLAY_STYLE_NAMES,kit.STYLE_NAMES);
});
test("overlay stylesheet contains all four visual skins and reduced-motion fallback",async()=>{
 const {readFile}=await import("node:fs/promises");
 const css=await readFile(new URL("../src/overlays.css",import.meta.url),"utf8");
 for(const style of ["material","liquid","flat","depth"])assert.ok(css.includes('[data-style="'+style+'"]'),"missing "+style+" overlay skin");
 assert.match(css,/@media\s*\(prefers-reduced-motion:\s*reduce\)/);
});

test("theme setters reject unsupported values without touching a DOM",()=>{
 assert.throws(()=>kit.setStyle("neon",{}),/Unknown UI style/);
 assert.throws(()=>kit.setTheme("sepia",{}),/Theme must be light or dark/);
});
