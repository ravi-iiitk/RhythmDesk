const assert = require('node:assert/strict');
const { EMERGENCY_QUESTION_COUNT, EMERGENCY_TIME_LIMIT_MS, generateEmergencyQuestions } = require('../dist/main/shared/emergencyMath');
assert.equal(EMERGENCY_QUESTION_COUNT, 20, 'Emergency access must require twenty correct answers');
assert.equal(EMERGENCY_TIME_LIMIT_MS, 10 * 60_000, 'Emergency challenge has a ten-minute limit');
// Independent parser: multiply before evaluating addition and subtraction left to right.
function evaluate(prompt) {
  const expression = prompt.replace(/\s*=\s*\?$/, '');
  assert.match(expression, /^\d+(?: [×+−] \d+){8}$/);
  const tokens = expression.split(' ');
  let total = 0;
  let sign = 1;
  let term = Number(tokens[0]);
  for (let i = 1; i < tokens.length; i += 2) {
    const op = tokens[i], value = Number(tokens[i + 1]);
    if (op === '×') term *= value;
    else { total += sign * term; sign = op === '+' ? 1 : -1; term = value; }
  }
  return total + sign * term;
}
let seed = 73421;
const random = () => { seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0; return seed / 4294967296; };
let history = [];
const variants = new Set();
for (let round = 0; round < 100; round++) {
  const questions = generateEmergencyQuestions(history, random);
  assert.equal(questions.length, EMERGENCY_QUESTION_COUNT);
  assert.equal(new Set(questions.map(q => q.prompt)).size, EMERGENCY_QUESTION_COUNT);
  for (const q of questions) {
    assert.ok(!history.includes(q.prompt), `Repeated recent question: ${q.prompt}`);
    assert.ok(Number.isSafeInteger(q.answer) && q.answer > 0, q.prompt);
    assert.equal(q.answer, evaluate(q.prompt), q.prompt);
    variants.add(q.id);
  }
  history = [...history, ...questions.map(q => q.prompt)].slice(-300);
}
assert.equal(variants.size, 4);
console.log('Emergency arithmetic: 2,000 correct expressions, 4 layouts and recent non-repetition passed');
