// The on-phone scam-text model: logistic regression on character n-grams, trained offline by
// scripts/train_scam_model.py and shipped as weights. Text never leaves the device.
// featurize() must stay identical to the Python and Kotlin (ScamTextModel.kt) copies.
import tsv from './scam_model.js';

export function featurize(text) {
  const t = String(text || '').toLowerCase().replace(/[\u{10000}-\u{10FFFF}]/gu, '').replace(/[0-9]/g, '0');
  const grams = new Set();
  for (const word of t.trim().split(/[ \t\n\r]+/)) {
    if (!word) continue;
    const w = ` ${word} `;
    for (let n = 2; n <= 4; n++) for (let i = 0; i + n <= w.length; i++) grams.add(w.slice(i, i + n));
  }
  return grams;
}

export function parseModel(text) {
  const [head, ...rows] = text.split('\n').filter(Boolean);
  const weights = new Map();
  for (const row of rows) {
    const tab = row.lastIndexOf('\t');
    weights.set(row.slice(0, tab), Number(row.slice(tab + 1)));
  }
  return { bias: Number(head), weights };
}

export const model = parseModel(tsv);

// Returns the probability that the text is a scam, and the words that pushed it there most.
export function predict(m, text) {
  let z = m.bias;
  for (const g of featurize(text)) z += m.weights.get(g) || 0;
  const top = [...new Set(String(text || '').toLowerCase().split(/[^\p{L}\p{M}]+/u))]
    .filter((w) => w.length > 2)
    .map((w) => [w, [...featurize(w)].reduce((s, g) => s + (m.weights.get(g) || 0), 0)])
    .filter(([, s]) => s > 1)
    .sort((a, b) => b[1] - a[1])
    .slice(0, 5)
    .map(([w]) => w);
  return { probability: 1 / (1 + Math.exp(-z)), top };
}
