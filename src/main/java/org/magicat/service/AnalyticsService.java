package org.magicat.service;

import io.swagger.annotations.Api;
import org.magicat.model.ProjectList;
import org.magicat.model.Variant;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * This Service provides a lot of the functionality for the processing of spreadsheets and other data for
 * Variants in the lists of Variants by keys
 */
@Api("Tools for processing spreadsheets and filling in data")
public interface AnalyticsService {

    byte[] processSpreadsheet(String filename);
    List<Variant> importSpreadsheet(String filename, String key) throws IOException;
    byte[] processVariants(List<Variant> variants);

    void assignTiers(Variant v, Map<String, Integer> pageCounts, List<String> geneSynonyms);
    void assignTiers(Variant v);
    String processCodes(String code);

    void scoreKeywords(Variant variant, List<ProjectList> pl, boolean useSupporting, boolean useCount);
    void scoreKeywords(List<Variant> variants, List<ProjectList> pl, boolean useSupporting, boolean useCount);

    Set<String> missingFullTextArticles(String filename);

    byte[] processVariants(List<Variant> variants, java.util.function.BooleanSupplier cancelled);
}
