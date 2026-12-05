// Japanese lookup using hoshidicts' text processor, deinflector and query, collecting every rule chain that leads to
// each entry at its winning match length and normalization step count.
#pragma once

#include <cstddef>
#include <vector>

#include "hoshidicts/deinflector.hpp"
#include "hoshidicts/lookup.hpp"
#include "hoshidicts/query.hpp"

namespace screenlate_japanese {

struct JapaneseLookupResult {
  LookupResult result;
  std::vector<std::vector<TransformGroup>> other_traces;
};

// Looks up prefixes of [lookup_string] up to [scan_length] characters, keeping every unique deinflection chain per
// `(expression, reading)` that matches its part-of-speech rules at the winning `(matched, preprocessor_steps)`.
std::vector<JapaneseLookupResult> lookup_japanese(const DictionaryQuery& query, const Deinflector& deinflector,
                                                  const std::string& lookup_string, size_t scan_length,
                                                  const LookupOptions& options);

}  // namespace screenlate_japanese
