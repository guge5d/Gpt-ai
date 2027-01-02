import test from "node:test";
import assert from "node:assert/strict";
import { defaultGlassParameters } from "../dist/types.js";

test("default optical parameters are finite and within expected control ranges", () => {
  for (const [name, value] of Object.entries(defaultGlassParameters)) {
    const values = Array.isArray(value) ? value : [value];
    assert.ok(values.every(Number.isFinite), name + " must contain only finite numbers");
  }
  assert.equal(defaultGlassParameters.lensing, 1);
  assert.equal(defaultGlassParameters.saturation, 1);
  assert.ok(defaultGlassParameters.aberration >= 0 && defaultGlassParameters.aberration <= 0.5);
  assert.ok(defaultGlassParameters.press >= 0 && defaultGlassParameters.press <= 1);
  assert.equal(defaultGlassParameters.light.length, 2);
  assert.equal(defaultGlassParameters.rim.length, 4);
});
