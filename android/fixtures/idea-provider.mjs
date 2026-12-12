// Preload only into a disposable standalone test server. There is no
// fallback to the network, even for an unexpected model or endpoint.
import assert from 'node:assert/strict';
assert.equal(process.env.HOSTNAME, '127.0.0.1');
assert.equal(process.env.APP_URL, 'http://127.0.0.1:18064');
assert.equal(process.env.SOUS_CHEF_TEST_IDEAS, 'fixture');
globalThis.fetch = async (url, options) => {
  assert.equal(String(url), 'https://api.openai.com/v1/chat/completions');
  const body = JSON.parse(options.body);
  assert.equal(body.model, 'fixture-ideas');
  const prompt = JSON.parse(body.messages[1].content);
  assert.equal(prompt.preferences, 'Quick');
  const ingredients = ['Rice', 'Beans'].map(name => ({ name, quantity: 100, unit: 'g' }));
  assert.deepEqual(prompt.pantry.sort((a, b) => b.name.localeCompare(a.name)), ingredients);
  const draft = {
    title: 'Fixture bowls', description: 'For device tests', servings: 2, totalTimeMinutes: 20,
    ingredients, steps: [{ text: 'Combine.' }],
  };
  console.log('Served local recipe fixture');
  return Response.json({ choices: [{ finish_reason: 'stop', message: { content: JSON.stringify(draft) } }] });
};
