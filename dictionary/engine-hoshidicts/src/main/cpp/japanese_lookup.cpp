#include "japanese_lookup.hpp"

#include <utf8.h>

#include <algorithm>
#include <climits>
#include <map>
#include <optional>
#include <sstream>
#include <string>
#include <string_view>
#include <unordered_map>
#include <utility>

#include "text_processor/text_processor.hpp"

namespace screenlate_japanese {
namespace {

std::vector<std::string> split_whitespace(const std::string& str) {
  std::vector<std::string> result;
  std::istringstream iss(str);
  std::string token;
  while (iss >> token) {
    result.push_back(std::move(token));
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

  std::stable_sort(
      results.begin(), results.end(),
      [&auto_frequency_dictionaries, frequency_dictionary, frequency_descending, primary_reading](
          const JapaneseLookupResult& wrapped_a, const JapaneseLookupResult& wrapped_b) {
        const auto& a = wrapped_a.result;
        const auto& b = wrapped_b.result;
        if (!primary_reading.empty()) {
          const bool primary_a = a.term.reading == primary_reading;
          const bool primary_b = b.term.reading == primary_reading;
          if (primary_a != primary_b) return primary_a;
        }

        const auto len_a = utf8::distance(a.matched.begin(), a.matched.end());
        const auto len_b = utf8::distance(b.matched.begin(), b.matched.end());
        if (len_a != len_b) return len_a > len_b;

        if (a.preprocessor_steps != b.preprocessor_steps) return a.preprocessor_steps < b.preprocessor_steps;

        if (a.trace.size() != b.trace.size()) return a.trace.size() < b.trace.size();

        const bool match_a = a.term.expression == a.deinflected;
        const bool match_b = b.term.expression == b.deinflected;
        if (match_a != match_b) return match_a;

        for (const auto& dictionary_name : auto_frequency_dictionaries) {
          const int freq_a = get_freq_value_for_dict(a.term, dictionary_name, false).value_or(INT_MAX);
          const int freq_b = get_freq_value_for_dict(b.term, dictionary_name, false).value_or(INT_MAX);
          if (freq_a != freq_b) return freq_a < freq_b;
        }

        if (frequency_dictionary.has_value()) {
          const auto freq_a = get_freq_value_for_dict(a.term, *frequency_dictionary, frequency_descending);
          const auto freq_b = get_freq_value_for_dict(b.term, *frequency_dictionary, frequency_descending);
          if (freq_a.has_value() != freq_b.has_value()) return freq_a.has_value();
          if (freq_a.has_value() && *freq_a != *freq_b) {
            return frequency_descending ? *freq_a > *freq_b : *freq_a < *freq_b;
          }
        }

        if (a.term.score != b.term.score) return a.term.score > b.term.score;

        const bool a_reading_expr = a.term.expression == a.term.reading;
        const bool b_reading_expr = b.term.expression == b.term.reading;
        return a_reading_expr > b_reading_expr;
      });

  return results;
}

}  // namespace screenlate_japanese
