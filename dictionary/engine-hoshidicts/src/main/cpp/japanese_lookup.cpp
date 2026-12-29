#include "japanese_lookup.hpp"

#include <utf8.h>

#include <algorithm>
#include <climits>
#include <map>
#include <numeric>
#include <optional>
#include <string>
#include <string_view>
#include <unordered_map>
#include <utility>

#include "text_processor/text_processor.hpp"

namespace screenlate_japanese {
namespace {

bool is_ascii_space(char c) {
  return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == '\v';
}

std::vector<std::string> split_whitespace(std::string_view str) {
  std::vector<std::string> result;
  size_t pos = 0;
  while (pos < str.size()) {
    while (pos < str.size() && is_ascii_space(str[pos])) pos++;
    const size_t start = pos;
    while (pos < str.size() && !is_ascii_space(str[pos])) pos++;
    if (pos > start) result.emplace_back(str.substr(start, pos - start));
  }
  return result;
}

std::optional<int> get_freq_value_for_dict(const TermResult& term, std::string_view dictionary_name, bool descending) {
  std::optional<int> frequency;
  for (const auto& frequency_entry : term.frequencies) {
    if (frequency_entry.dict_name != dictionary_name || frequency_entry.frequencies.empty()) {
      continue;
    }
    for (const auto& candidate : frequency_entry.frequencies) {
      if (candidate.value < 0) {
        continue;
      }
      frequency = frequency.has_value() ? std::optional<int>(descending ? std::max(*frequency, candidate.value)
                                                                        : std::min(*frequency, candidate.value))
                                        : std::optional<int>(candidate.value);
    }
  }
  return frequency;
}

bool same_trace(const std::vector<TransformGroup>& a, const std::vector<TransformGroup>& b) {
  if (a.size() != b.size()) return false;
  for (size_t i = 0; i < a.size(); i++) {
    if (a[i].name != b[i].name) return false;
  }
  return true;
}

struct Entry {
  size_t matched_len = 0;
  LookupResult result;
  std::vector<std::vector<TransformGroup>> chains;
};

}  // namespace

std::vector<JapaneseLookupResult> lookup_japanese(const DictionaryQuery& query, const Deinflector& deinflector,
                                                  const std::string& lookup_string, size_t scan_length,
                                                  const LookupOptions& options) {
  std::unordered_map<std::string, std::vector<TermResult>> cache;
  auto terms_for = [&](const std::string& text) -> const std::vector<TermResult>& {
    auto it = cache.find(text);
    if (it == cache.end()) it = cache.emplace(text, query.query(text)).first;
    return it->second;
  };

  std::map<std::pair<std::string, std::string>, Entry> result_map;

  const size_t text_len = utf8::distance(lookup_string.begin(), lookup_string.end());
  const size_t start = std::min(scan_length, text_len);
  auto search_str_it = lookup_string.begin();
  utf8::advance(search_str_it, start, lookup_string.end());

  for (size_t i = start; i > 0; i--) {
    std::string search_str(lookup_string.begin(), search_str_it);
    auto processor_results = text_processor::process(search_str);
    for (const auto& variant : processor_results) {
      auto deinflection_results = deinflector.deinflect(variant.text);
      for (auto& deinflection : deinflection_results) {
        const auto& terms = terms_for(deinflection.text);
        for (const auto& term : terms) {
          if (deinflection.conditions != 0) {
            if (term.rules.empty()) continue;
            const auto dict_conditions = Deinflector::pos_to_conditions(split_whitespace(term.rules));
            if ((dict_conditions & deinflection.conditions) == 0) {
              continue;
            }
          }
          auto key = std::make_pair(term.expression, term.reading);
          auto it = result_map.find(key);
          if (it == result_map.end()) {
            Entry entry;
            entry.matched_len = i;
            entry.result = LookupResult{.matched = search_str,
                                        .deinflected = deinflection.text,
                                        .trace = deinflection.trace,
                                        .term = term,
                                        .preprocessor_steps = variant.steps};
            entry.chains.push_back(deinflection.trace);
            result_map.emplace(std::move(key), std::move(entry));
            continue;
          }
          Entry& existing = it->second;
          // `i` strictly decreases, so a later hit can never have a longer matched prefix.
          if (i < existing.matched_len) continue;
          if (variant.steps > existing.result.preprocessor_steps) continue;
          if (variant.steps < existing.result.preprocessor_steps) {
            existing.result.matched = search_str;
            existing.result.deinflected = deinflection.text;
            existing.result.trace = deinflection.trace;
            existing.result.preprocessor_steps = variant.steps;
            existing.chains.clear();
            existing.chains.push_back(deinflection.trace);
            continue;
          }
          const bool known = std::any_of(existing.chains.begin(), existing.chains.end(), [&](const auto& chain) {
            return same_trace(chain, deinflection.trace);
          });
          if (!known) {
            existing.chains.push_back(deinflection.trace);
          }
          const size_t new_len = deinflection.trace.size();
          const size_t cur_len = existing.result.trace.size();
          const bool new_exact = term.expression == deinflection.text;
          const bool cur_exact = existing.result.term.expression == existing.result.deinflected;
          if (new_len < cur_len || (new_len == cur_len && !cur_exact && new_exact)) {
            existing.result.matched = search_str;
            existing.result.deinflected = deinflection.text;
            existing.result.trace = deinflection.trace;
          }
        }
      }
    }
    if (i > 1) {
      utf8::prior(search_str_it, lookup_string.begin());
    }
  }

  std::vector<JapaneseLookupResult> results;
  results.reserve(result_map.size());
  for (auto& [key, entry] : result_map) {
    JapaneseLookupResult item;
    item.result = std::move(entry.result);
    if (!item.result.trace.empty()) {
      std::vector<std::vector<TransformGroup>> extras;
      for (auto& chain : entry.chains) {
        if (!chain.empty() && !same_trace(chain, item.result.trace)) {
          extras.push_back(std::move(chain));
        }
      }
      std::stable_sort(extras.begin(), extras.end(),
                       [](const auto& a, const auto& b) { return a.size() < b.size(); });
      item.other_traces = std::move(extras);
    }
    results.push_back(std::move(item));
  }

  std::vector<std::string> auto_frequency_dictionaries;
  std::optional<std::string_view> frequency_dictionary;
  bool frequency_descending = false;
  switch (options.frequency_order) {
    case LookupFrequencyOrder::Auto:
      auto_frequency_dictionaries = query.get_freq_dict_order();
      break;
    case LookupFrequencyOrder::Ascending:
    case LookupFrequencyOrder::Descending:
      if (options.frequency_dictionary.has_value()) {
        const auto names = query.get_freq_dict_order();
        if (std::ranges::find(names, *options.frequency_dictionary) != names.end()) {
          frequency_dictionary = *options.frequency_dictionary;
          frequency_descending = options.frequency_order == LookupFrequencyOrder::Descending;
        }
      }
      break;
    case LookupFrequencyOrder::Disabled:
      break;
  }
  std::string_view primary_reading;
  if (options.primary_reading.has_value()) {
    primary_reading = *options.primary_reading;
  }

  if (results.size() > 1) {
    struct SortKey {
      bool is_primary = false;
      size_t matched_len = 0;
      int preprocessor_steps = 0;
      size_t trace_size = 0;
      bool exact_match = false;
      std::vector<int> auto_freqs;
      std::optional<int> sort_freq;
      int score = 0;
      bool reading_is_expr = false;
    };
    std::vector<SortKey> keys;
    keys.reserve(results.size());
    for (const auto& wrapped : results) {
      const auto& r = wrapped.result;
      SortKey key;
      key.is_primary = !primary_reading.empty() && r.term.reading == primary_reading;
      key.matched_len = static_cast<size_t>(utf8::distance(r.matched.begin(), r.matched.end()));
      key.preprocessor_steps = r.preprocessor_steps;
      key.trace_size = r.trace.size();
      key.exact_match = r.term.expression == r.deinflected;
      if (!auto_frequency_dictionaries.empty()) {
        key.auto_freqs.reserve(auto_frequency_dictionaries.size());
        for (const auto& dictionary_name : auto_frequency_dictionaries) {
          key.auto_freqs.push_back(get_freq_value_for_dict(r.term, dictionary_name, false).value_or(INT_MAX));
        }
      }
      if (frequency_dictionary.has_value()) {
        key.sort_freq = get_freq_value_for_dict(r.term, *frequency_dictionary, frequency_descending);
      }
      key.score = r.term.score;
      key.reading_is_expr = r.term.expression == r.term.reading;
      keys.push_back(std::move(key));
    }
    std::vector<size_t> order(results.size());
    std::iota(order.begin(), order.end(), 0);
    std::stable_sort(order.begin(), order.end(), [&keys, frequency_descending](size_t ia, size_t ib) {
      const auto& a = keys[ia];
      const auto& b = keys[ib];
      if (a.is_primary != b.is_primary) return a.is_primary;
      if (a.matched_len != b.matched_len) return a.matched_len > b.matched_len;
      if (a.preprocessor_steps != b.preprocessor_steps) return a.preprocessor_steps < b.preprocessor_steps;
      if (a.trace_size != b.trace_size) return a.trace_size < b.trace_size;
      if (a.exact_match != b.exact_match) return a.exact_match;
      for (size_t i = 0; i < a.auto_freqs.size(); i++) {
        if (a.auto_freqs[i] != b.auto_freqs[i]) return a.auto_freqs[i] < b.auto_freqs[i];
      }
      if (a.sort_freq.has_value() != b.sort_freq.has_value()) return a.sort_freq.has_value();
      if (a.sort_freq.has_value() && *a.sort_freq != *b.sort_freq) {
        return frequency_descending ? *a.sort_freq > *b.sort_freq : *a.sort_freq < *b.sort_freq;
      }
      if (a.score != b.score) return a.score > b.score;
      return a.reading_is_expr > b.reading_is_expr;
    });
    std::vector<JapaneseLookupResult> sorted;
    sorted.reserve(results.size());
    for (size_t idx : order) sorted.push_back(std::move(results[idx]));
    results = std::move(sorted);
  }

  return results;
}

}  // namespace screenlate_japanese
