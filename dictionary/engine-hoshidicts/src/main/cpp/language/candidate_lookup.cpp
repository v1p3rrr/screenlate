#include "candidate_lookup.hpp"

#include <utf8.h>

#include <algorithm>
#include <climits>
#include <map>
#include <numeric>
#include <stdexcept>
#include <string_view>
#include <unordered_set>

#include <glaze/glaze.hpp>

#include "../form_of.hpp"

namespace screenlate_language {
// glaze reflection needs types with linkage.
namespace candidate_json {

// As the script writes it: JavaScript's bit operations give signed 32-bit numbers.
struct RawCandidate {
  std::string o;
  std::string t;
  std::string d;
  int s = 0;
  int64_t c = 0;
  std::vector<std::vector<std::string>> r;
  bool u = false;
  std::vector<std::string> g;
  bool f = false;
  int p = -1;
  bool l = false;
};

}  // namespace candidate_json

namespace {

using candidate_json::RawCandidate;

// A text to look up and how the scanned text led to it.
struct Pending {
  std::string matched;
  int steps = 0;
  uint32_t conditions = 0;
  std::vector<Chain> chains;
  std::string text;
  bool untyped = false;
  // The text whose form-of entry led to [text]; empty for a candidate.
  std::string from;
  // The scanned text after the text preprocessors, where the chains start.
  std::string origin;
  // Definition tags one of which a glossary needs, kept along form-of steps unless [free_lemmas]; empty for any.
  std::vector<std::string> tags;
  // Whether a form-of entry with no tags or a respelled one led here (CandidateResult::respelled).
  bool respelled = false;
  // Whether the lemmas this text's form-of entries lead to need none of [tags] (LanguageCandidate::f).
  bool free_lemmas = false;
  // Whether only the text's own entries count, not its form-of entries (LanguageCandidate::l).
  bool own_entries_only = false;
};

struct Match {
  std::string matched;
  std::string deinflected;
  int steps = 0;
  std::vector<Chain> chains;
  TermResult term;
  bool respelled = false;
};

bool is_ascii_space(char c) {
  return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == '\v';
}

template <typename Fn>
bool for_each_token(std::string_view text, Fn&& fn) {
  size_t pos = 0;
  while (pos < text.size()) {
    while (pos < text.size() && is_ascii_space(text[pos])) pos++;
    const size_t start = pos;
    while (pos < text.size() && !is_ascii_space(text[pos])) pos++;
    if (pos > start && !fn(text.substr(start, pos - start))) return false;
  }
  return true;
}

uint32_t flags_of(std::string_view rules, const std::unordered_map<std::string_view, uint32_t>& part_of_speech_flags) {
  uint32_t flags = 0;
  for_each_token(rules, [&](std::string_view token) {
    auto it = part_of_speech_flags.find(token);
    if (it != part_of_speech_flags.end()) flags |= it->second;
    return true;
  });
  return flags;
}

// Whether an entry with part of speech [rules] fits the conditions of [p]; an entry without one fits an untyped
// candidate too (see `isUntypedPhrasalVerb` and `untypedRules` in the language script).
bool fits(const Pending& p, std::string_view rules,
          const std::unordered_map<std::string_view, uint32_t>& part_of_speech_flags) {
  if (p.conditions == 0 || (p.conditions & flags_of(rules, part_of_speech_flags)) != 0) return true;
  return p.untyped && std::all_of(rules.begin(), rules.end(), is_ascii_space);
}

// Whether a glossary with [definition_tags] (space-separated) fits [tags]: it names one of them, or none at all.
bool has_tag(std::string_view definition_tags, const std::vector<std::string>& tags) {
  if (tags.empty()) return true;
  bool any = false;
  bool matched = false;
  for_each_token(definition_tags, [&](std::string_view token) {
    any = true;
    for (const auto& tag : tags) {
      if (token == tag) {
        matched = true;
        return false;
      }
    }
    return true;
  });
  return matched || !any;
}

// Per-term cached stripped glossaries and inline form-of items so `strip_form_of` runs at most once per (headword, glossary).
struct CachedTerm {
  TermResult term;
  // Indexed in parallel with `term.glossaries`.
  std::vector<std::vector<screenlate_form_of::FormOfItem>> inline_form_of;
};

std::optional<int> frequency_in(const TermResult& term, const std::string& dictionary, bool descending) {
  std::optional<int> best;
  for (const auto& entry : term.frequencies) {
    if (entry.dict_name != dictionary) continue;
    for (const auto& f : entry.frequencies) {
      if (f.value < 0) continue;
      if (!best.has_value()) {
        best = f.value;
      } else {
        best = descending ? std::max(*best, f.value) : std::min(*best, f.value);
      }
    }
  }
  return best;
}

size_t length_of(const std::string& text) { return utf8::unchecked::distance(text.begin(), text.end()); }

size_t shortest(const std::vector<Chain>& chains) {
  size_t best = SIZE_MAX;
  for (const auto& chain : chains) best = std::min(best, chain.size());
  return best == SIZE_MAX ? 0 : best;
}

// Whether [a] is a better match of its headword than [b]: Yomitan's order before frequencies.
bool has_form(const Chain& chain) {
  return std::any_of(chain.begin(), chain.end(), [](const ChainStep& step) { return step.form; });
}

bool shortest_has_form(const std::vector<Chain>& chains) {
  const size_t length = shortest(chains);
  return std::any_of(chains.begin(), chains.end(), [&](const Chain& chain) {
    return chain.size() == length && has_form(chain);
  });
}

bool better(const Match& a, const Match& b, bool prefer_dictionary_forms) {
  const size_t length_a = length_of(a.matched);
  const size_t length_b = length_of(b.matched);
  if (length_a != length_b) return length_a > length_b;
  if (a.steps != b.steps) return a.steps < b.steps;
  if (a.respelled != b.respelled) return b.respelled;
  const size_t chain_a = shortest(a.chains);
  const size_t chain_b = shortest(b.chains);
  if (chain_a != chain_b) return chain_a < chain_b;
  if (prefer_dictionary_forms) {
    const bool form_a = shortest_has_form(a.chains);
    const bool form_b = shortest_has_form(b.chains);
    if (form_a != form_b) return form_a;
  }
  const bool exact_a = a.term.expression == a.deinflected;
  const bool exact_b = b.term.expression == b.deinflected;
  return exact_a && !exact_b;
}

}  // namespace

std::vector<LanguageCandidate> parse_candidates(const std::string& json) {
  std::vector<RawCandidate> raw;
  if (auto error = glz::read<glz::opts{.error_on_unknown_keys = false}>(raw, json)) {
    throw std::runtime_error("candidates: " + glz::format_error(error, json));
  }
  std::vector<LanguageCandidate> result;
  result.reserve(raw.size());
  for (auto& c : raw) {
    result.push_back({std::move(c.o), std::move(c.t), std::move(c.d), c.s, static_cast<uint32_t>(c.c), std::move(c.r), c.u,
                      std::move(c.g), c.f, c.p, c.l});
  }
  return result;
}

std::unordered_map<std::string, uint32_t> parse_part_of_speech_flags(const std::string& json) {
  std::unordered_map<std::string, int64_t> raw;
  if (auto error = glz::read_json(raw, json)) {
    throw std::runtime_error("part of speech flags: " + glz::format_error(error, json));
  }
  std::unordered_map<std::string, uint32_t> result;
  for (const auto& [name, flags] : raw) result.emplace(name, static_cast<uint32_t>(flags));
  return result;
}

std::vector<CandidateResult> lookup_candidates(const DictionaryQuery& query, const std::vector<const FormOfTable*>& tables,
                                               const std::vector<LanguageCandidate>& candidates,
                                               const std::unordered_map<std::string, uint32_t>& part_of_speech_flags,
                                               const CandidateLookupOptions& options) {
  std::unordered_map<std::string_view, uint32_t> pos_flags;
  pos_flags.reserve(part_of_speech_flags.size());
  for (const auto& [name, flags] : part_of_speech_flags) {
    pos_flags.emplace(std::string_view(name), flags);
  }

  std::unordered_map<std::string, std::vector<CachedTerm>> cache;
  auto terms_for = [&](const std::string& text) -> const std::vector<CachedTerm>& {
    auto it = cache.find(text);
    if (it == cache.end()) {
      std::vector<TermResult> raw = query.query(text);
      std::vector<CachedTerm> stripped;
      stripped.reserve(raw.size());
      for (auto& term : raw) {
        CachedTerm cached;
        cached.inline_form_of.resize(term.glossaries.size());
        for (size_t i = 0; i < term.glossaries.size(); i++) {
          term.glossaries[i].glossary =
              screenlate_form_of::strip_form_of(term.glossaries[i].glossary, cached.inline_form_of[i]);
        }
        cached.term = std::move(term);
        stripped.push_back(std::move(cached));
      }
      it = cache.emplace(text, std::move(stripped)).first;
    }
    return it->second;
  };

  std::vector<Match> matches;
  // Adds the terms of [p] that have definitions; the lemmas its form-of entries lead to go to [next]. Returns whether
  // [p]'s text has definitions of its own.
  auto visit = [&](const Pending& p, std::vector<Pending>& next) {
    bool has_definitions = false;
    std::vector<FormOf> form_of;
    for (const auto& cached : terms_for(p.text)) {
      const auto& term = cached.term;
      if (!fits(p, term.rules, pos_flags)) continue;
      std::vector<size_t> kept;
      kept.reserve(term.glossaries.size());
      for (size_t i = 0; i < term.glossaries.size(); i++) {
        const auto& g = term.glossaries[i];
        if (!has_tag(g.definition_tags, p.tags)) continue;
        for (const auto& item : cached.inline_form_of[i]) {
          form_of.push_back({item.lemma, item.tags, term.rules});
        }
        if (!g.glossary.empty()) kept.push_back(i);
      }
      if (kept.empty()) continue;
      TermResult copy;
      copy.expression = term.expression;
      copy.reading = term.reading;
      copy.rules = term.rules;
      copy.score = term.score;
      copy.frequencies = term.frequencies;
      copy.pitches = term.pitches;
      copy.glossaries.reserve(kept.size());
      for (size_t i : kept) copy.glossaries.push_back(term.glossaries[i]);
      has_definitions = true;
      matches.push_back({p.matched, p.text, p.steps, p.chains, std::move(copy), p.respelled});
    }
    if (p.own_entries_only) {
      form_of.clear();
    } else {
      for (const FormOfTable* table : tables) {
        for (auto& item : table->find(p.text)) {
          if (!fits(p, item.rules, pos_flags)) continue;
          form_of.push_back(std::move(item));
        }
      }
    }
    // Whether [lemma] is the headword the text is itself: its own entry, which every entry of the text fits, or a
    // headword the text spells without its marks (kuca for kuća, an entry of the table without tags).
    auto is_itself = [&](const std::string& lemma) {
      if (lemma == p.text && has_definitions && p.conditions == 0) return true;
      return std::any_of(form_of.begin(), form_of.end(),
                         [&](const FormOf& other) { return other.tags.empty() && other.lemma == lemma; });
    };
    for (const auto& item : form_of) {
      // A lemma that is the text itself, reached through another text, adds nothing: Yomitan's Ukrainian rules take
      // книга for the plural of книго, which a dictionary lists as the vocative of книга.
      if (item.lemma == p.origin && p.text != p.origin) continue;
      // A form with the letters of the headword the text is itself (kuća, genitive plural of kuća; שלום, the construct
      // form of שלום) would only add its tags beside that headword, which Yomitan shows and the app leaves out. Text
      // with the form's own marks (שְׁלוֹם) is not the headword itself and keeps them.
      if (!item.tags.empty() && is_itself(item.lemma)) continue;
      Pending lemma{p.matched, p.steps, 0, {}, item.lemma, false, p.text, p.origin,
                    p.free_lemmas ? std::vector<std::string>{} : p.tags,
                    p.respelled || item.tags.empty() || item.respelled};
      for (const auto& chain : p.chains) {
        auto extended = chain;
        for (const auto& tag : item.tags) extended.push_back({tag, true});
        lemma.chains.push_back(std::move(extended));
      }
      next.push_back(std::move(lemma));
    }
    return has_definitions;
  };

  // Visits [start] and follows their form-of entries: one step, as Yomitan; a second one only from a lemma that is
  // itself only a form (шокирующее → шокирующий → шокировать), and not back to the text it came from (Jansen → Janssen
  // → Jansen).
  auto follow = [&](const std::vector<Pending>& start) {
    std::vector<Pending> lemmas;
    for (const auto& p : start) visit(p, lemmas);
    std::vector<Pending> second;
    for (const auto& lemma : lemmas) {
      std::vector<Pending> further;
      if (visit(lemma, further)) continue;
      for (auto& next : further) {
        if (next.text != lemma.from) second.push_back(std::move(next));
      }
    }
    std::vector<Pending> ignored;
    for (const auto& lemma : second) visit(lemma, ignored);
  };
  auto pending_of = [](const LanguageCandidate& candidate) {
    Pending p{candidate.o, candidate.s, candidate.c, {}, candidate.d, candidate.u, {}, candidate.t, candidate.g,
              false, candidate.f, candidate.l};
    for (const auto& rules : candidate.r) {
      Chain& chain = p.chains.emplace_back();
      for (const auto& rule : rules) chain.push_back({rule});
    }
    if (p.chains.empty()) p.chains.emplace_back();
    return p;
  };

  std::vector<Pending> plain;
  std::vector<const LanguageCandidate*> fallback;
  for (const auto& candidate : candidates) {
    if (candidate.p >= 0) {
      fallback.push_back(&candidate);
    } else {
      plain.push_back(pending_of(candidate));
    }
  }
  follow(plain);
  // Fallback rules only for a scanned text that nothing else found, by rank (fewer preprocessor steps first at the
  // same rank), until one of them finds an entry.
  if (!fallback.empty()) {
    std::unordered_set<std::string> found;
    for (const auto& match : matches) found.insert(match.matched);
    std::stable_sort(fallback.begin(), fallback.end(), [](const LanguageCandidate* a, const LanguageCandidate* b) {
      return a->p != b->p ? a->p < b->p : a->s < b->s;
    });
    for (const LanguageCandidate* candidate : fallback) {
      if (found.count(candidate->o) != 0) continue;
      const size_t before = matches.size();
      follow({pending_of(*candidate)});
      if (matches.size() > before) found.insert(candidate->o);
    }
  }

  // Every match of a headword, keyed by expression and reading.
  std::map<std::pair<std::string, std::string>, std::vector<Match*>> by_term;
  for (auto& match : matches) by_term[{match.term.expression, match.term.reading}].push_back(&match);

  std::vector<CandidateResult> results;
  for (auto& [key, group] : by_term) {
    Match* best = group.front();
    for (Match* match : group) {
      if (better(*match, *best, options.prefer_dictionary_forms)) best = match;
    }
    CandidateResult result{best->matched, best->deinflected, {}, best->steps, std::move(best->term), best->respelled};
    for (const Match* match : group) {
      if (match->matched != result.matched || match->steps != result.preprocessor_steps) continue;
      for (const auto& chain : match->chains) {
        if (std::find(result.chains.begin(), result.chains.end(), chain) == result.chains.end()) {
          result.chains.push_back(chain);
        }
      }
    }
    std::stable_sort(result.chains.begin(), result.chains.end(),
                     [&](const auto& a, const auto& b) {
                       if (a.size() != b.size()) return a.size() < b.size();
                       return options.prefer_dictionary_forms && has_form(a) && !has_form(b);
                     });
    results.push_back(std::move(result));
  }

  if (results.size() > 1) {
    struct SortKey {
      bool is_primary = false;
      size_t matched_len = 0;
      int preprocessor_steps = 0;
      bool respelled = false;
      size_t shortest_chain = 0;
      bool shortest_form = false;
      bool exact_match = false;
      std::optional<int> frequency;
      int score = 0;
    };
    std::vector<SortKey> keys;
    keys.reserve(results.size());
    for (const auto& r : results) {
      SortKey key;
      key.is_primary = options.primary_reading.has_value() && r.term.reading == *options.primary_reading;
      key.matched_len = length_of(r.matched);
      key.preprocessor_steps = r.preprocessor_steps;
      key.respelled = r.respelled;
      key.shortest_chain = shortest(r.chains);
      key.shortest_form = options.prefer_dictionary_forms && shortest_has_form(r.chains);
      key.exact_match = r.term.expression == r.deinflected;
      if (options.frequency_dictionary.has_value()) {
        key.frequency = frequency_in(r.term, *options.frequency_dictionary, options.frequency_descending);
      }
      key.score = r.term.score;
      keys.push_back(key);
    }
    std::vector<size_t> order(results.size());
    std::iota(order.begin(), order.end(), 0);
    const bool descending = options.frequency_descending;
    std::stable_sort(order.begin(), order.end(), [&keys, descending](size_t ia, size_t ib) {
      const auto& a = keys[ia];
      const auto& b = keys[ib];
      if (a.is_primary != b.is_primary) return a.is_primary;
      if (a.matched_len != b.matched_len) return a.matched_len > b.matched_len;
      if (a.preprocessor_steps != b.preprocessor_steps) return a.preprocessor_steps < b.preprocessor_steps;
      if (a.respelled != b.respelled) return b.respelled;
      if (a.shortest_chain != b.shortest_chain) return a.shortest_chain < b.shortest_chain;
      if (a.shortest_form != b.shortest_form) return a.shortest_form;
      if (a.exact_match != b.exact_match) return a.exact_match;
      if (a.frequency.has_value() != b.frequency.has_value()) return a.frequency.has_value();
      if (a.frequency.has_value() && *a.frequency != *b.frequency) {
        return descending ? *a.frequency > *b.frequency : *a.frequency < *b.frequency;
      }
      return a.score > b.score;
    });
    std::vector<CandidateResult> sorted;
    sorted.reserve(results.size());
    for (size_t idx : order) sorted.push_back(std::move(results[idx]));
    results = std::move(sorted);
  }
  if (options.max_results >= 0 && results.size() > static_cast<size_t>(options.max_results)) {
    results.resize(static_cast<size_t>(options.max_results));
  }
  return results;
}

std::vector<std::string> listed_headword_texts(const std::vector<LanguageCandidate>& candidates,
                                               const std::vector<const HeadwordList*>& lists) {
  std::vector<std::string> texts;
  if (lists.empty()) return texts;
  for (const auto& candidate : candidates) {
    const bool free = candidate.r.empty() ||
                      std::any_of(candidate.r.begin(), candidate.r.end(), [](const auto& chain) { return chain.empty(); });
    if (!free || (candidate.c != 0 && !candidate.u)) continue;
    if (std::find(texts.begin(), texts.end(), candidate.o) != texts.end()) continue;
    if (std::any_of(lists.begin(), lists.end(), [&](const HeadwordList* list) { return list->contains(candidate.d); })) {
      texts.push_back(candidate.o);
    }
  }
  return texts;
}

}  // namespace screenlate_language
