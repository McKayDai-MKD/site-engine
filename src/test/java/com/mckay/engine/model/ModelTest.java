package com.mckay.engine.model;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ModelTest {
    @Test void variableHoldsNameAndValue() {
        Variable v = new Variable("category", "fittings");
        assertEquals("category", v.propertyName());
        assertEquals("fittings", v.propertyValue());
    }

    @Test void uiComponentHoldsIdTemplateAndDefaults() {
        UiComponent c = new UiComponent("product-list", "<div>{{ category }}</div>",
            List.of(new Variable("category", "fittings")));
        assertEquals("product-list", c.componentId());
        assertEquals("<div>{{ category }}</div>", c.templateCode());
        assertEquals(1, c.defaultVariables().size());
    }

    @Test void uiComponentHasNoDefaultConstructor() {
        UiComponent c = new UiComponent("x", "<b>ok</b>");
        assertTrue(c.defaultVariables().isEmpty());
    }

    @Test void renderResultHoldsHtml() {
        assertEquals("<b>ok</b>", new RenderResult("<b>ok</b>").html());
    }
}
