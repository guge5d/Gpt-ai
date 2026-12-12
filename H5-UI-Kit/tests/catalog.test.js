import test from "node:test";
import assert from "node:assert/strict";
import { ELEMENTS, ELEMENT_COUNT, ELEMENT_GROUPS } from "../src/element-catalog.js";

test("WHATWG catalog contains 115 standard element entries", () => {
  assert.equal(ELEMENT_COUNT, 115);
  assert.equal(ELEMENTS.length, 115);
});

test("element tags are unique and headings are counted independently", () => {
  const tags = ELEMENTS.map(item => item.tag);
  assert.equal(new Set(tags).size, 115);
  for (const tag of ["h1","h2","h3","h4","h5","h6"]) assert.ok(tags.includes(tag));
  assert.ok(!tags.includes("h1-h6"));
});

test("catalog entries include a section, namespace and specification URL", () => {
  for (const item of ELEMENTS) {
    assert.ok(item.group);
    assert.ok(["HTML","SVG","MathML"].includes(item.namespace));
    const isHtmlSpec = item.spec.startsWith("https://html.spec.whatwg.org/");
    const isSvgSpec = item.tag === "svg" && item.spec.startsWith("https://w3c.github.io/svgwg/");
    const isMathMlSpec = item.tag === "math" && item.spec.startsWith("https://w3c.github.io/mathml-core/");
    assert.ok(isHtmlSpec || isSvgSpec || isMathMlSpec, `unexpected specification URL for <${item.tag}>`);
  }
  assert.equal(ELEMENT_GROUPS.length, 11);
});

test("core native controls and embedded content are present", () => {
  for (const tag of ["button","input","select","textarea","dialog","details","video","audio","canvas","svg","math"]) {
    assert.ok(ELEMENTS.some(item => item.tag === tag), "missing <" + tag + ">");
  }
});
