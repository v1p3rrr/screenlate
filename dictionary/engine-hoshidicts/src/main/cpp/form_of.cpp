#include "form_of.hpp"

#include <utf8.h>

#include <map>
#include <tuple>
#include <unordered_map>
#include <utility>

#include <glaze/glaze.hpp>

namespace screenlate_form_of {
namespace {

bool is_space(char c) { return c == ' ' || c == '\t' || c == '\n' || c == '\r'; }

// Scans top-level elements of a JSON array without heap allocations; returns true only if at least one top-level
// element begins with '[', which is required for form-of tuples `["lemma", ["tag", ...]]`.
bool has_top_level_array_element(std::string_view sv) {
  size_t pos = 0;
  while (pos < sv.size() && is_space(sv[pos])) pos++;
  if (pos >= sv.size() || sv[pos] != '[') return false;
  pos++;
  int depth = 1;
  bool expect_element = true;
  bool in_string = false;
  while (pos < sv.size()) {
    const char c = sv[pos++];
    if (in_string) {
      if (c == '\\') {
        if (pos < sv.size()) pos++;
      } else if (c == '"') {
        in_string = false;
      }
      continue;
    }
    if (expect_element) {
      if (is_space(c)) continue;
      if (c == ']') return false;
      if (c == '[') return true;
      expect_element = false;
    }
    switch (c) {
      case '"':
        in_string = true;
        break;
      case '{':
      case '[':
        depth++;
        break;
      case '}':
      case ']':
        depth--;
        if (depth == 0) return false;
        break;
      case ',':
        if (depth == 1) expect_element = true;
        break;
      default:
        break;
    }
  }
  return false;
}

size_t length_of(const std::string& text) { return utf8::unchecked::distance(text.begin(), text.end()); }

// Whether [a] matches the scanned text better than [b], in the order hoshidicts and Yomitan sort by before frequencies.
bool better(const LookupResult& a, const LookupResult& b) {
  const size_t length_a = length_of(a.matched);
  const size_t length_b = length_of(b.matched);
  if (length_a != length_b) return length_a > length_b;
  if (a.preprocessor_steps != b.preprocessor_steps) return a.preprocessor_steps < b.preprocessor_steps;
  return a.trace.size() < b.trace.size();
}

// Moves the form-of items of [term]'s glossaries to [items] and drops the glossaries left empty.
void strip_term(TermResult& term, std::vector<FormOfItem>& items) {
  for (auto& glossary : term.glossaries) glossary.glossary = strip_form_of(glossary.glossary, items);
  std::erase_if(term.glossaries, [](const GlossaryEntry& g) { return g.glossary.empty(); });
}

// What a result's form-of items carry over to the lemmas they lead to.
struct Source {
  std::string matched;
  std::vector<TransformGroup> trace;
  int preprocessor_steps = 0;
  std::string reading;
};

bool is_kana_codepoint(uint32_t cp) {
  return (cp >= 0x3040 && cp <= 0x309F) ||  // Hiragana
         (cp >= 0x30A0 && cp <= 0x30FF) ||  // Katakana
         (cp >= 0x31F0 && cp <= 0x31FF) ||  // Katakana Phonetic Extensions
         (cp >= 0xFF65 && cp <= 0xFF9F);    // Halfwidth Katakana
}

bool is_all_kana(const std::string& text) {
  if (text.empty()) return false;
  auto it = text.begin();
  auto end = text.end();
  while (it < end) {
    uint32_t cp = utf8::unchecked::next(it);
    if (!is_kana_codepoint(cp)) return false;
  }
  return true;
}

uint32_t to_hiragana(uint32_t cp) {
  if (cp >= 0x30A1 && cp <= 0x30F6) return cp - 0x60;
  return cp;
}

std::string normalize_kana(const std::string& text) {
  std::string result;
  auto it = text.begin();
  auto end = text.end();
  while (it < end) {
    uint32_t cp = utf8::unchecked::next(it);
    utf8::unchecked::append(to_hiragana(cp), std::back_inserter(result));
  }
  return result;
}

}  // namespace

std::string strip_form_of(const std::string& glossary, std::vector<FormOfItem>& items) {
  if (!has_top_level_array_element(glossary)) return glossary;
  std::vector<glz::raw_json> parts;
  if (glz::read_json(parts, glossary)) return glossary;
  std::vector<size_t> kept_indices;
  kept_indices.reserve(parts.size());
  bool removed = false;
  for (size_t i = 0; i < parts.size(); i++) {
    const std::string& raw = parts[i].str;
    size_t first = 0;
    while (first < raw.size() && is_space(raw[first])) first++;
    std::tuple<std::string, std::vector<std::string>> parsed;
    if (first < raw.size() && raw[first] == '[' && !glz::read_json(parsed, raw) && !std::get<0>(parsed).empty()) {
      removed = true;
      items.push_back({std::move(std::get<0>(parsed)), std::move(std::get<1>(parsed))});
      continue;
    }
    kept_indices.push_back(i);
  }
  if (!removed) return glossary;
  if (kept_indices.empty()) return std::string();
  std::string rest = "[";
  for (size_t idx = 0; idx < kept_indices.size(); idx++) {
    if (idx > 0) rest += ',';
    rest += parts[kept_indices[idx]].str;
  }
  rest += ']';
  return rest;
}

std::vector<screenlate_japanese::JapaneseLookupResult> follow_form_of(
    const DictionaryQuery& query, std::vector<screenlate_japanese::JapaneseLookupResult> results) {
  std::vector<std::vector<FormOfItem>> items(results.size());
  std::vector<Source> sources(results.size());
  bool any = false;
  for (size_t i = 0; i < results.size(); i++) {
    auto& base = results[i].result;
    strip_term(base.term, items[i]);
    if (items[i].empty()) continue;
    any = true;
    std::string source_reading;
    if (!base.deinflected.empty() && is_all_kana(base.deinflected)) {
      source_reading = base.deinflected;
    } else if (!base.term.reading.empty() && is_all_kana(base.term.reading)) {
      source_reading = base.term.reading;
    } else if (is_all_kana(base.term.expression)) {
      source_reading = base.term.expression;
    }
    sources[i] = {base.matched, base.trace, base.preprocessor_steps, std::move(source_reading)};
  }
  if (!any) return results;

  // Each kept result stays in its place, followed by the new terms its form-of items lead to.
  using Key = std::pair<std::string, std::string>;
  std::vector<std::vector<screenlate_japanese::JapaneseLookupResult>> slots(results.size());
  std::map<Key, std::pair<size_t, size_t>> placed;
  for (size_t i = 0; i < results.size(); i++) {
    auto& base = results[i].result;
    if (base.term.glossaries.empty()) continue;
    placed.emplace(Key{base.term.expression, base.term.reading}, std::pair{i, size_t{0}});
    slots[i].push_back(std::move(results[i]));
  }

  std::unordered_map<std::string, std::vector<TermResult>> lemmas;
  for (size_t i = 0; i < results.size(); i++) {
    if (items[i].empty()) continue;
    const std::string normalized_source_reading =
        sources[i].reading.empty() ? std::string() : normalize_kana(sources[i].reading);
    for (const auto& item : items[i]) {
      auto found = lemmas.find(item.lemma);
      if (found == lemmas.end()) {
        std::vector<TermResult> terms = query.query(item.lemma);
        // One step, as Yomitan: the lemma's own form-of items are dropped, not followed.
        std::vector<FormOfItem> further;
        for (auto& term : terms) strip_term(term, further);
        std::erase_if(terms, [](const TermResult& t) { return t.glossaries.empty(); });
        found = lemmas.emplace(item.lemma, std::move(terms)).first;
      }
      for (const auto& term : found->second) {
        if (!normalized_source_reading.empty()) {
          std::string term_reading = term.reading;
          if (term_reading.empty() && is_all_kana(term.expression)) {
            term_reading = term.expression;
          }
          if (!term_reading.empty() && normalize_kana(term_reading) != normalized_source_reading) {
            continue;
          }
        }
        LookupResult lemma{.matched = sources[i].matched,
                           .deinflected = item.lemma,
                           .trace = sources[i].trace,
                           .term = term,
                           .preprocessor_steps = sources[i].preprocessor_steps};
        for (const auto& tag : item.tags) lemma.trace.push_back(TransformGroup{tag, ""});
        Key key{term.expression, term.reading};
        auto existing = placed.find(key);
        if (existing == placed.end()) {
          placed.emplace(std::move(key), std::pair{i, slots[i].size()});
          slots[i].push_back({std::move(lemma), {}});
        } else {
          auto& current = slots[existing->second.first][existing->second.second];
          if (better(lemma, current.result)) current = {std::move(lemma), {}};
        }
      }
    }
  }

  std::vector<screenlate_japanese::JapaneseLookupResult> followed;
  for (auto& slot : slots) {
    for (auto& result : slot) followed.push_back(std::move(result));
  }
  return followed;
}

}  // namespace screenlate_form_of
