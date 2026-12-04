package com.mckay.engine.datasource;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CollectionRegistryTest {
    @Test void resolvesPluralPath() {
        CollectionRegistry r = new CollectionRegistry(Map.of("product", "products", "news-center", "news-centers"));
        assertEquals("products", r.pluralPath("product"));
        assertEquals("news-centers", r.pluralPath("news-center"));
    }

    @Test
    void resolvesGdoCollectionPluralPaths() {
        CollectionRegistry r = new CollectionRegistry(Map.of(
            "case", "cases",
            "testimonial", "testimonials",
            "boundary", "boundaries",
            "faq", "faqs"));
        assertEquals("cases", r.pluralPath("case"));
        assertEquals("testimonials", r.pluralPath("testimonial"));
        assertEquals("boundaries", r.pluralPath("boundary"));
        assertEquals("faqs", r.pluralPath("faq"));
    }

    @Test void containsChecksCollectionName() {
        CollectionRegistry r = new CollectionRegistry(Map.of("product", "products"));
        assertTrue(r.contains("product"));
        assertFalse(r.contains("nope"));
    }

    @Test void unknownCollectionThrows() {
        CollectionRegistry r = new CollectionRegistry(Map.of("product", "products"));
        assertThrows(IllegalArgumentException.class, () -> r.pluralPath("ghost"));
    }

    @Test
    void reverseLooksUpSingularName() {
        CollectionRegistry reg = new CollectionRegistry(Map.of("news-center", "news-centers", "product", "products"));
        assertEquals("news-center", reg.singularName("news-centers"));
        assertEquals("product", reg.singularName("products"));
    }

    @Test
    void reverseLookupUnknownThrows() {
        CollectionRegistry reg = new CollectionRegistry(Map.of("product", "products"));
        assertThrows(IllegalArgumentException.class, () -> reg.singularName("unknowns"));
    }
}
