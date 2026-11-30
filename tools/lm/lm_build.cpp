// Builds assets/lm.bin: vocabulary + quantised unigram/bigram/trigram log-probs (stupid-backoff style) from plain-text corpora.
// usage: lm_build out.bin maxVocab minUnigram t2 t3 weight:file [weight:file ...]
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <string>
#include <unordered_map>
#include <vector>
using namespace std;

static const unordered_map<string,string> CONTR = {
 {"dont","don't"},{"cant","can't"},{"im","i'm"},{"ive","i've"},{"thats","that's"},{"whats","what's"},{"isnt","isn't"},{"doesnt","doesn't"},
 {"didnt","didn't"},{"couldnt","couldn't"},{"wouldnt","wouldn't"},{"shouldnt","shouldn't"},{"arent","aren't"},{"wasnt","wasn't"},{"werent","weren't"},
 {"havent","haven't"},{"hasnt","hasn't"},{"youre","you're"},{"theyre","they're"},{"theres","there's"},{"wont","won't"}};

struct Tok { string low, orig; bool initial; };

// Tokenise one line into tokens; boundaries are encoded as an empty token (sentence break / unknown char run).
static void tokenize(const string& line, vector<Tok>& out) {
    out.clear();
    size_t i = 0, n = line.size(); bool initial = true;
    while (i < n) {
        unsigned char c = line[i];
        if (isalpha(c)) {
            size_t j = i;
            while (j < n && (isalpha((unsigned char)line[j]) || (line[j] == '\'' && j + 1 < n && isalpha((unsigned char)line[j + 1]) && j > i))) j++;
            string orig = line.substr(i, j - i), low = orig;
            for (auto& ch : low) ch = tolower(ch);
            { auto ct = CONTR.find(low); if (ct != CONTR.end()) { low = ct->second; orig = low; if (isupper((unsigned char)line[i])) orig[0] = toupper(orig[0]); } }
            bool bad = low.size() > 20 || (j < n && (unsigned char)line[j] >= 128 && false);
            // a word glued to digits/underscores (e.g. "abc123") is not a normal word
            if (j < n && (isdigit((unsigned char)line[j]) || line[j] == '_')) bad = true;
            if (i > 0 && (isdigit((unsigned char)line[i - 1]) || line[i - 1] == '_' || line[i-1]=='@' || line[i-1]=='#' || line[i-1]=='/')) bad = true;
            if (bad) { out.push_back({"", "", false}); initial = true; }
            else { out.push_back({low, orig, initial}); initial = false; }
            while (j < n && (isalnum((unsigned char)line[j]) || line[j] == '_')) j++;   // skip rest of glued token
            i = j;
        } else if (c == '.' || c == '!' || c == '?') {
            out.push_back({"", "", false}); initial = true; i++;
        } else if (isdigit(c)) {
            while (i < n && (isalnum((unsigned char)line[i]))) i++;
            out.push_back({"", "", false}); initial = true;
        } else i++;
    }
    out.push_back({"", "", false});
}

static unordered_map<string,int> dictSet;
static bool has3(const string& s) { return s.size() >= 3 && dictSet.count(s); }
// dictionary word, or a regular inflection of one (plural, -ed, -ing, -ly, -er, -est ...)
static bool known(const string& w) {
    if (dictSet.count(w)) return true;
    size_t n = w.size(); if (n < 4) return false;
    auto ends = [&](const char* suf) { string t(suf); return n > t.size() + 2 && w.compare(n - t.size(), t.size(), t) == 0; };
    // stem check; plural -s/-es may use short stems, everything else needs a stem of 4+ letters; a dropped final "e" is only restored for -ed/-ing/-er/-est/-able
    auto stems = [&](size_t cut, bool restoreE, size_t minStem) { string b = w.substr(0, n - cut); if (b.size() < minStem) return false; if (has3(b) && b.size() >= minStem) return true; if (restoreE && has3(b + "e")) return true; if (b.size() > 3 && b[b.size() - 1] == b[b.size() - 2] && has3(b.substr(0, b.size() - 1))) return true; if (b.size() > 3 && b.back() == 'i' && has3(b.substr(0, b.size() - 1) + "y")) return true; return false; };
    if (ends("ies") && has3(w.substr(0, n - 3) + "y")) return true;
    if (ends("es") && stems(2, false, 3)) return true;
    if (ends("s") && !ends("ss") && stems(1, false, 3)) return true;
    if (ends("ed") && stems(2, true, 4)) return true;
    if (ends("ing") && stems(3, true, 4)) return true;
    if (ends("ly") && stems(2, false, 4)) return true;
    if (ends("ers") && stems(3, true, 4)) return true;
    if (ends("er") && stems(2, true, 4)) return true;
    if (ends("est") && stems(3, true, 4)) return true;
    if (ends("ness") && stems(4, false, 4)) return true;
    if (ends("ment") && stems(4, false, 4)) return true;
    if (ends("able") && stems(4, true, 4)) return true;
    return false;
}

struct Corpus { double w; string path; };

int main(int argc, char** argv) {
    if (argc < 7) { fprintf(stderr, "usage\n"); return 1; }
    string outPath = argv[1]; int maxVocab = atoi(argv[2]); long minUni = atol(argv[3]); long t2 = atol(argv[4]), t3 = atol(argv[5]);
    vector<Corpus> corp;
    for (int a = 6; a < argc; a++) { string s = argv[a]; size_t p = s.find(':'); corp.push_back({atof(s.substr(0, p).c_str()), s.substr(p + 1)}); }

    // ---- pass 1: unigrams + cased forms -------------------------------------------------------------
    unordered_map<string, double> uni;
    unordered_map<string, unordered_map<string, double>> cased;   // low -> orig -> count (non-initial only)
    vector<Tok> toks; string line;
    for (auto& c : corp) {
        ifstream f(c.path); long ln = 0;
        while (getline(f, line)) {
            tokenize(line, toks);
            for (auto& t : toks) if (!t.low.empty()) { uni[t.low] += c.w; if (!t.initial) cased[t.low][t.orig] += c.w; }
            if (++ln % 500000 == 0) fprintf(stderr, "pass1 %s %ld\n", c.path.c_str(), ln);
        }
    }
    vector<pair<string, double>> words(uni.begin(), uni.end());
    sort(words.begin(), words.end(), [](auto& a, auto& b) { return a.second != b.second ? a.second > b.second : a.first < b.first; });
    { const char* dp = getenv("DICT"); if (dp) { ifstream df(dp); string w; while (getline(df, w)) dictSet[w] = 1; } }
    unordered_map<string,int> misspell; { const char* mp = getenv("MISSPELL"); if (mp) { ifstream mf(mp); string w; while (getline(mf, w)) misspell[w] = 1; } }
    long nonDictMin = getenv("NONDICT_MIN") ? atol(getenv("NONDICT_MIN")) : 150;
    vector<pair<string, double>> vocab;
    for (auto& w : words) {
        if (!dictSet.empty() && !known(w.first) && w.first.find('\'') == string::npos && w.second < nonDictMin) continue;
        if ((int)vocab.size() >= maxVocab) break; if (w.second < minUni) break;
        if (misspell.count(w.first) && !dictSet.count(w.first)) continue;      // listed common misspelling that is not an English word
        // drop obvious junk: single letters other than a / i, and 2-letter non-words are kept only if frequent enough (handled by minUni)
        if (w.first.size() == 1 && w.first != "a" && w.first != "i") continue;
        vocab.push_back(w); }
    // drop non-dictionary words that look like typos of a much more frequent word (edit distance 1)
    if (!dictSet.empty()) {
        unordered_map<string,double> cnt; for (auto& w : vocab) cnt[w.first] = w.second;
        vector<pair<string,double>> keep; int dropped = 0;
        for (auto& w : vocab) {
            bool typo = false;
            if (!known(w.first) && w.first.find('\'') == string::npos) {
                const string& x = w.first; size_t n = x.size();
                auto chk = [&](const string& y) { auto it = cnt.find(y); if (it != cnt.end() && (it->second >= 400 * w.second || (w.second < 60 && it->second >= 25 * w.second))) typo = true; };
                for (size_t i = 0; i < n && !typo; i++) { chk(x.substr(0, i) + x.substr(i + 1)); if (i + 1 < n) { string y = x; swap(y[i], y[i + 1]); auto it = cnt.find(y); if (it != cnt.end() && it->second >= 30 * w.second) typo = true; } for (char c = 'a'; c <= 'z' && !typo; c++) { string y = x; y[i] = c; chk(y); chk(x.substr(0, i) + c + x.substr(i)); } }
                for (char c = 'a'; c <= 'z' && !typo; c++) chk(x + c);
            }
            if (typo) dropped++; else keep.push_back(w);
        }
        vocab.swap(keep); fprintf(stderr, "dropped %d typo-like words\n", dropped);
    }
    int V = vocab.size();
    unordered_map<string, int> id; id.reserve(V * 2);
    for (int i = 0; i < V; i++) id[vocab[i].first] = i + 1;     // 0 = <s>
    fprintf(stderr, "vocab %d (min count %.0f)\n", V, vocab.back().second);
    double total = 0; for (auto& w : vocab) total += w.second;

    // ---- pass 2: n-gram counts --------------------------------------------------------------------------
    vector<uint64_t> b2, b3; b2.reserve(60000000); b3.reserve(120000000);
    vector<double> startCount(1, 0);
    long sentStarts = 0;
    for (auto& c : corp) {
        ifstream f(c.path); long ln = 0; int reps = max(1, (int)lround(c.w));
        while (getline(f, line)) {
            tokenize(line, toks);
            uint64_t u = 0, v = 0;     // 0 = <s>
            for (auto& t : toks) {
                if (t.low.empty()) { u = 0; v = 0; continue; }
                auto it = id.find(t.low);
                if (it == id.end()) { u = 0; v = 0; continue; }       // OOV breaks the context
                uint64_t w = it->second;
                for (int r = 0; r < reps; r++) { b2.push_back((v << 17) | w); if (u || v) b3.push_back((u << 34) | (v << 17) | w); else b3.push_back(((uint64_t)0 << 34) | (0 << 17) | w); }
                if (v == 0) sentStarts += reps;
                u = v; v = w;
            }
            if (++ln % 500000 == 0) fprintf(stderr, "pass2 %s %ld (b3=%zu)\n", c.path.c_str(), ln, b3.size());
        }
    }
    // the "(0,0,w)" trigram entries above duplicate sentence-start bigrams; drop them
    { vector<uint64_t> k; k.reserve(b3.size()); for (auto x : b3) if ((x >> 17) != 0) k.push_back(x); b3.swap(k); }
    fprintf(stderr, "sorting %zu bigrams %zu trigrams\n", b2.size(), b3.size());
    sort(b2.begin(), b2.end()); sort(b3.begin(), b3.end());

    // ---- RLE + context totals -------------------------------------------------------------------------
    struct E { uint64_t key; uint32_t c; };
    auto rle = [](vector<uint64_t>& v) { vector<E> o; size_t i = 0; while (i < v.size()) { size_t j = i; while (j < v.size() && v[j] == v[i]) j++; o.push_back({v[i], (uint32_t)(j - i)}); i = j; } vector<uint64_t>().swap(v); return o; };
    vector<E> e2 = rle(b2), e3 = rle(b3);
    // bigram context totals c(v) (v in 0..V): sum of all bigram counts with context v (unpruned)
    vector<double> ctx2(V + 1, 0);
    for (auto& e : e2) ctx2[e.key >> 17] += e.c;
    // trigram context totals c(u,v)
    unordered_map<uint64_t, double> ctx3; ctx3.reserve(e3.size() / 2);
    for (auto& e : e3) ctx3[e.key >> 17] += e.c;

    auto q = [](double p) { int x = (int)lround(-log2(p) * 8.0); return (uint8_t)max(0, min(255, x)); };

    // ---- build tables ---------------------------------------------------------------------------------------
    vector<uint32_t> off2(V + 2, 0); vector<uint32_t> next2; vector<uint8_t> pr2;
    { size_t k = 0; for (int c = 0; c <= V; c++) { off2[c] = next2.size();
        while (k < e2.size() && (int)(e2[k].key >> 17) == c) { if (e2[k].c >= t2) { next2.push_back(e2[k].key & 0x1FFFF); pr2.push_back(q(e2[k].c / ctx2[c])); } k++; } }
      off2[V + 1] = next2.size(); }
    vector<uint64_t> keys3; vector<uint32_t> off3; vector<uint32_t> next3; vector<uint8_t> pr3;
    { size_t k = 0; while (k < e3.size()) { uint64_t ck = e3[k].key >> 17; size_t s = next3.size(); double tot = ctx3[ck];
        while (k < e3.size() && (e3[k].key >> 17) == ck) { if (e3[k].c >= t3) { next3.push_back(e3[k].key & 0x1FFFF); pr3.push_back(q(e3[k].c / tot)); } k++; }
        if (next3.size() > s) { keys3.push_back(ck); off3.push_back(s); } } off3.push_back(next3.size()); }
    vector<uint8_t> pr1(V); for (int i = 0; i < V; i++) pr1[i] = q(vocab[i].second / total);

    // cased display forms
    vector<pair<int, string>> forms;
    for (int i = 0; i < V; i++) {
        const string& low = vocab[i].first; auto it = cased.find(low); if (it == cased.end()) continue;
        double tot = 0; string best; double bc = 0; for (auto& kv : it->second) { tot += kv.second; if (kv.second > bc) { bc = kv.second; best = kv.first; } }
        if (best != low && tot >= 5 && bc / tot >= 0.6) forms.push_back({i + 1, best});
    }
    if (id.count("i")) { bool has = false; for (auto& f : forms) if (f.first == id["i"]) has = true; if (!has) forms.push_back({id["i"], "I"}); }
    sort(forms.begin(), forms.end());

    // ---- write ------------------------------------------------------------------------------------------------
    FILE* o = fopen(outPath.c_str(), "wb");
    auto w32 = [&](uint32_t x) { fwrite(&x, 4, 1, o); };
    fwrite("LFLM", 1, 4, o); w32(1); w32(V); w32(next2.size()); w32(next3.size()); w32(keys3.size()); w32(forms.size());
    fwrite(pr1.data(), 1, V, o);
    for (int i = 0; i < V; i++) { uint8_t n = vocab[i].first.size(); fwrite(&n, 1, 1, o); fwrite(vocab[i].first.data(), 1, n, o); }
    for (auto& f : forms) { w32(f.first); uint8_t n = f.second.size(); fwrite(&n, 1, 1, o); fwrite(f.second.data(), 1, n, o); }
    fwrite(off2.data(), 4, off2.size(), o); fwrite(next2.data(), 4, next2.size(), o); fwrite(pr2.data(), 1, pr2.size(), o);
    fwrite(keys3.data(), 8, keys3.size(), o); fwrite(off3.data(), 4, off3.size(), o); fwrite(next3.data(), 4, next3.size(), o); fwrite(pr3.data(), 1, pr3.size(), o);
    fclose(o);
    fprintf(stderr, "V=%d bigrams=%zu trigrams=%zu ctx3=%zu forms=%zu\n", V, next2.size(), next3.size(), keys3.size(), forms.size());
    return 0;
}
