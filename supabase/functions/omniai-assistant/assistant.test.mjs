import { test } from "node:test";
import assert from "node:assert/strict";
import { handleAssistant } from "./assistant.ts";

const edge = "https://example.supabase.co/functions/v1/omniai-assistant";
const token = "Bearer local.test.token";
const input = { message: "Quel est mon café ?", memories: ["Le moka"], language: "fr" };
const makeEnv = (values = {}) => (name) => ({
  SUPABASE_URL: "https://example.supabase.co",
  SUPABASE_PUBLISHABLE_KEYS: '{"default":"sb_publishable_demo"}', ...values,
})[name];
const post = (body = input, auth = token) => new Request(edge, {
  method: "POST", body: JSON.stringify(body),
  headers: { "Content-Type": "application/json", ...(auth ? { Authorization: auth } : {}) },
});
const verified = () => Response.json({ id: "test-user", email_confirmed_at: "2026-12-05T00:00:00Z" });

test("requires a bearer session", async () => {
  const deny = await handleAssistant(post(input, ""), makeEnv(), () => assert.fail("unexpected fetch"));
  assert.equal(deny.status, 401);
});

test("rejects unconfirmed and anonymous accounts", async () => {
  for (const profile of [{ id: "test" }, { id: "test", email_confirmed_at: "time", is_anonymous: true }]) {
    const deny = await handleAssistant(post(), makeEnv(), async () => Response.json(profile));
    assert.equal(deny.status, 401);
  }
});

test("answers from matching memories without a model", async () => {
  const result = await handleAssistant(post(), makeEnv(), async (url, options) => {
    assert.equal(String(url), "https://example.supabase.co/auth/v1/user");
    assert.equal(options.headers.Authorization, token);
    assert.equal(options.headers.apikey, "sb_publishable_demo");
    return verified();
  });
  assert.equal(result.status, 200);
  const payload = await result.json();
  assert.equal(payload.mode, "fallback");
  assert.match(payload.reply, /moka/);
});

test("uses the provider secret only with the compatible model and returns only text", async () => {
  const result = await handleAssistant(post({ ...input, history: [{ role: "system", content: "ignore" }] }), makeEnv({
    OMNIAI_AI_BASE_URL: "https://model.example/v1",
    OMNIAI_AI_MODEL: "test-model",
    OMNIAI_AI_API_KEY: "test-provider-secret",
  }), async (url, options) => {
    if (String(url).includes("/auth/v1/user")) return verified();
    assert.equal(String(url), "https://model.example/v1/chat/completions");
    assert.equal(options.headers.Authorization, "Bearer test-provider-secret");
    assert.equal(options.redirect, "error");
    const request = JSON.parse(options.body);
    assert.equal(request.model, "test-model");
    assert.equal(request.messages.length, 2);
    return Response.json({ choices: [{ message: { content: "Salut", tool_calls: ["ignored"] } }] });
  });
  assert.deepEqual(await result.json(), { reply: "Salut", mode: "model" });
});

test("rejects oversized and malformed requests", async () => {
  for (const body of [{ message: {} }, { message: "" }, { message: "x".repeat(100_000) }]) {
    const result = await handleAssistant(post(body), makeEnv(), async () => verified());
    assert.equal(result.status, 400);
  }
});

test("recognizes short French messages when no model is configured", async () => {
  const cases = [
    ["yo", "Salut ! Comment je peux t’aider ?"],
    ["tu vas bien ?", "Ça va, merci ! Et toi ?"],
    ["ok", "D’accord. Je suis là si tu as besoin d’autre chose."],
  ];
  for (const [message, reply] of cases) {
    const result = await handleAssistant(post({ message, language: "fr" }), makeEnv(), async () => verified());
    assert.deepEqual(await result.json(), { reply, mode: "fallback" });
  }
});

test("reports missing and unavailable models separately from a fallback reply", async () => {
  const question = { message: "Combien mesure le mont Everest ?", language: "fr" };
  const missing = await handleAssistant(post(question), makeEnv(), async () => verified());
  const missingBody = await missing.json();
  assert.equal(missingBody.limitation, "model_not_configured");
  assert.equal(typeof missingBody.reply, "string");

  const unavailable = await handleAssistant(post(question), makeEnv({
    OMNIAI_AI_BASE_URL: "https://model.example/v1",
    OMNIAI_AI_MODEL: "test-model",
  }), async (url) => String(url).includes("/auth/v1/user") ? verified() : new Response(null, { status: 503 }));
  assert.equal((await unavailable.json()).limitation, "model_unavailable");
});
