// A small naive Bayes text model that trains on the phone in a few milliseconds and never
// sends text anywhere. It looks at single words and word pairs, and can say which words
// pushed a message towards "scam", so the app can show its reason instead of a bare score.

// Very common words carry no signal and, in a small training set, only add noise.
const STOP = new Set(('a an the to of in on at for from by with and or is are was be been will would can could ' +
  'you your yours i me my we our us he she it they them this that these those it is am do does did not no ' +
  'has have had there here then than so if as but all any into out up just now today hi dear sir madam ' +
  'hai hain ka ki ke ko se par aap aapka aapke mein mat ' +
  'ungal unga naan neenga illai').split(' '));

export function tokenize(text) {
  const words = String(text || '')
    .toLowerCase()
    .replace(/rs\.?\s?[\d,]+/g, ' amountx ')
    .replace(/\d+/g, ' numx ')
    .split(/[^a-zऀ-ॿ஀-௿]+/)
    .filter((w) => w.length > 1 && !STOP.has(w));
  const pairs = [];
  for (let i = 0; i < words.length - 1; i++) pairs.push(words[i] + '_' + words[i + 1]);
  return words.concat(pairs);
}

export function train(scam, normal) {
  const count = (docs) => {
    const freq = new Map();
    let total = 0;
    for (const doc of docs) {
      for (const t of new Set(tokenize(doc))) {
        freq.set(t, (freq.get(t) || 0) + 1);
        total++;
      }
    }
    return { freq, total };
  };
  const s = count(scam);
  const n = count(normal);
  const vocab = new Set([...s.freq.keys(), ...n.freq.keys()]);
  return { s, n, vocab: vocab.size, prior: Math.log(scam.length / normal.length) };
}

// Returns the probability that the text is a scam script, and the words that mattered most.
export function predict(model, text) {
  const tokens = [...new Set(tokenize(text))];
  let logOdds = model.prior;
  const weights = [];
  for (const t of tokens) {
    const ps = ((model.s.freq.get(t) || 0) + 1) / (model.s.total + model.vocab);
    const pn = ((model.n.freq.get(t) || 0) + 1) / (model.n.total + model.vocab);
    if (!model.s.freq.has(t) && !model.n.freq.has(t)) continue;
    const w = Math.log(ps / pn);
    logOdds += w;
    weights.push([t, w]);
  }
  const probability = 1 / (1 + Math.exp(-logOdds));
  const top = weights
    .filter(([t, w]) => w > 0.6 && !t.includes('_') && !/x$/.test(t))
    .sort((a, b) => b[1] - a[1])
    .slice(0, 5)
    .map(([t]) => t);
  return { probability, top };
}
