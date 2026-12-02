import assert from "node:assert/strict";
import test from "node:test";

test("Hikari exposes the eight supported languages and honors browser language in Auto", async () => {
  Object.defineProperty(globalThis, "navigator", { value: { languages: ["fr-FR", "pl-PL"] }, configurable: true });
  globalThis.localStorage = { getItem: () => '{"lang":"auto"}' };
  globalThis.document = { documentElement: {} };

  const { LANGS, LANG, REGION, supportedLanguage, ready } = await import("../web/y/i18n.js");
  await ready;
  assert.deepEqual(LANGS.map(([code]) => code), ["de", "en", "es", "pl", "ru", "zh", "ja", "ko"]);
  assert.equal(supportedLanguage("zh-Hant"), "zh");
  assert.equal(supportedLanguage("pt-BR"), "");
  assert.equal(LANG, "pl");
  assert.equal(REGION, "PL");
});
