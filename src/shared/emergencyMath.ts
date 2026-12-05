/** Arithmetic questions for deliberate emergency access. */
export interface EmergencyMathQuestion {
  id: string;
  prompt: string;
  answer: number;
}
export const EMERGENCY_QUESTION_COUNT = 20;
export const EMERGENCY_TIME_LIMIT_MS = 10 * 60 * 1000;

type RandomSource = () => number;
const integer = (random: RandomSource, min: number, max: number) => min + Math.floor(random() * (max - min + 1));

/** Generate longer, positive whole-number expressions using standard order of operations. */
function makeQuestion(random: RandomSource): EmergencyMathQuestion {
  const a = integer(random, 2, 9);
  const b = integer(random, 2, 9);
  const c = integer(random, 12, 35);
  const d = integer(random, 2, 5);
  const e = integer(random, 5, 35);
  const f = integer(random, 3, 20);
  const g = integer(random, 2, 15);
  const h = integer(random, 2, 9);
  const j = integer(random, 2, 5);
  const product1 = a * b;
  const product2 = c * d;
  const product3 = h * j;
  switch (integer(random, 0, 3)) {
    case 0:
      return { id: 'multiply-add-subtract', prompt: `${a} × ${b} + ${c} × ${d} + ${e} − ${f} + ${g} + ${h} × ${j} = ?`, answer: product1 + product2 + e - f + g + product3 };
    case 1:
      return { id: 'add-multiply', prompt: `${e} + ${a} × ${b} + ${c} × ${d} − ${f} + ${g} + ${h} × ${j} = ?`, answer: e + product1 + product2 - f + g + product3 };
    case 2:
      return { id: 'interleaved', prompt: `${c} × ${d} + ${e} − ${f} + ${a} × ${b} + ${g} + ${h} × ${j} = ?`, answer: product2 + e - f + product1 + g + product3 };
    default:
      return { id: 'subtract-middle', prompt: `${a} × ${b} + ${e} + ${c} × ${d} + ${g} − ${f} + ${h} × ${j} = ?`, answer: product1 + e + product2 + g - f + product3 };
  }
}

/** Avoid repeats within a set and, where possible, among previous questions. */
export function generateEmergencyQuestions(previous: readonly string[] = [], random: RandomSource = Math.random): EmergencyMathQuestion[] {
  const seen = new Set(previous);
  const result: EmergencyMathQuestion[] = [];
  for (let attempt = 0; attempt < 2000 && result.length < EMERGENCY_QUESTION_COUNT; attempt++) {
    const question = makeQuestion(random);
    if (seen.has(question.prompt)) continue;
    seen.add(question.prompt);
    result.push(question);
  }
  if (result.length !== EMERGENCY_QUESTION_COUNT) throw new Error('Unable to generate different questions');
  return result;
}
