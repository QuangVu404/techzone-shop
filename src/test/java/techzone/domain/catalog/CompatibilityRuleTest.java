package techzone.domain.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CompatibilityRuleTest {
    private static final Instant AT = Instant.parse("2026-12-04T00:00:00Z");

    @Test void unrelatedVerifiedFactsAndUnknownPoliciesNeverEstablishCompatibility() {
        var p = variant(1, spec("RAM", "16", "GB"));
        var a = variant(2, spec("STORAGE", "512", "GB"));
        for (String type : List.of("HID", "HID_BLUETOOTH", "USB_C_DOCK", "USB_C_PD", "USB_C_CHARGER", "MODEL_FIT", "UNKNOWN"))
            assertThat(rule(type, p, a).hasVerifiedTechnicalEvidence()).as(type).isFalse();
        assertThat(rule("UNKNOWN", variant(1, spec("PORTS", "USB-C Power Delivery", null)),
                variant(2, spec("CONNECTOR", "USB-C", null), spec("POWER_DELIVERY", "100", "W")))
                .hasVerifiedTechnicalEvidence()).isFalse();
    }

    @Test void bluetoothRequiresReviewedBluetoothOnBothSides() {
        var p = variant(1, spec("BLUETOOTH", "6.0", null));
        var a = variant(2, spec("CONNECTOR", "Bluetooth, USB-A", null));
        assertThat(rule("HID_BLUETOOTH", p, a).hasVerifiedTechnicalEvidence()).isTrue();
        p.replaceTechnicalSpecs(List.of(spec("PORTS", "USB-C Power Delivery", null)));
        assertThat(rule("HID_BLUETOOTH", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        p.replaceTechnicalSpecs(List.of(spec("BLUETOOTH", "No Bluetooth", null)));
        assertThat(rule("HID", p, a).hasVerifiedTechnicalEvidence()).isFalse();
    }

    @Test void cableAndDockRequirePowerAndDisplayEvidenceAsApplicable() {
        var p = variant(1, spec("PORTS", "USB Type-C Power Delivery", null));
        var a = variant(2, spec("CONNECTOR", "Type-C", null), spec("POWER_DELIVERY", "100", "W"));
        assertThat(rule("USB_C_PD", p, a).hasVerifiedTechnicalEvidence()).isTrue();
        assertThat(rule("USB_C_DOCK", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        p.replaceTechnicalSpecs(List.of(spec("PORTS", "USB-C DisplayPort Power Delivery", null)));
        assertThat(rule("USB_C_DOCK", p, a).hasVerifiedTechnicalEvidence()).isTrue();
        for (String value : List.of("0", "-10", "100 W", "1e9", "NaN")) {
            a.replaceTechnicalSpecs(List.of(spec("CONNECTOR", "USB-C", null), spec("POWER_DELIVERY", value, "W")));
            assertThat(rule("USB_C_PD", p, a).hasVerifiedTechnicalEvidence()).as(value).isFalse();
        }
    }

    @Test void chargerRequiresConfirmedOutputConnectorAndSufficientPowerInWatts() {
        var p = variant(1, spec("CONNECTOR", "USB-C", null), spec("CHARGING_WIRED", "20", "W"));
        var a = variant(2, spec("OUTPUT_CONNECTOR", "USB-C", null), spec("POWER_DELIVERY", "40", "W"));
        assertThat(rule("USB_C_CHARGER", p, a).hasVerifiedTechnicalEvidence()).isTrue();
        a.replaceTechnicalSpecs(List.of(spec("CONNECTOR", "Adapter product name", null), spec("POWER_DELIVERY", "60", "W")));
        assertThat(rule("USB_C_CHARGER", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        a.replaceTechnicalSpecs(List.of(spec("OUTPUT_CONNECTOR", "Lightning", null), spec("CONNECTOR", "USB-C", null), spec("POWER_DELIVERY", "60", "W")));
        assertThat(rule("USB_C_CHARGER", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        a.replaceTechnicalSpecs(List.of(spec("OUTPUT_CONNECTOR", "Not USB-C", null), spec("POWER_DELIVERY", "60", "W")));
        assertThat(rule("USB_C_CHARGER", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        a.replaceTechnicalSpecs(List.of(spec("CONNECTOR", "USB-C", null), spec("POWER_DELIVERY", "10", "W")));
        assertThat(rule("USB_C_CHARGER", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        a.replaceTechnicalSpecs(List.of(spec("CONNECTOR", "USB-C", null), spec("POWER_DELIVERY", "100", "MAH")));
        assertThat(rule("USB_C_CHARGER", p, a).hasVerifiedTechnicalEvidence()).isFalse();
    }

    @Test void modelFitUsesVerifiedTechnicalFitFactsAndNeverMetadataOrProductName() {
        var p = variant(1, spec("DEVICE_MODEL", "Nova X", null));
        var a = variant(2, spec("SUPPORTED_MODEL", "Nova X", null));
        assertThat(rule("MODEL_FIT", p, a).hasVerifiedTechnicalEvidence()).isTrue();
        a.replaceTechnicalSpecs(List.of(spec("MODEL", "Nova X", null)));
        assertThat(rule("MODEL_FIT", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        a.replaceTechnicalSpecs(List.of(spec("SUPPORTED_MODEL", "Nova X Pro", null)));
        assertThat(rule("MODEL_FIT", p, a).hasVerifiedTechnicalEvidence()).isFalse();
    }

    @Test void duplicateUnattestedAndRejectedEvidenceFailsClosed() {
        var p = variant(1, spec("BLUETOOTH", "6.0", null));
        var a = variant(2, spec("CONNECTOR", "Bluetooth", null));
        var r = rule("HID", p, a);
        r.reject("Not reviewed for this pair", AT);
        assertThat(r.hasVerifiedTechnicalEvidence()).isFalse();
        r.approve(AT);
        a.replaceTechnicalSpecs(List.of(new TechnicalSpec(1, "CONNECTOR", "Bluetooth", null, "TECHZONE_TGDD_V1", AT, false)));
        assertThat(r.hasVerifiedTechnicalEvidence()).isFalse();
        a.replaceTechnicalSpecs(List.of(spec("CONNECTOR", "Bluetooth", null), spec("connector", "USB-A", null)));
        assertThat(r.hasVerifiedTechnicalEvidence()).isFalse();
    }

    @Test void dataCableDoesNotRequireOrEstablishPowerDeliveryOrVideo() {
        var p = variant(1, spec("USB_DATA_CONNECTOR", "USB-C", null));
        var a = accessory(2, "Cable", spec("CABLE_CONNECTORS", "USB-C - USB-C", null), spec("DATA_TRANSFER_SUPPORTED", "Có", null));
        assertThat(rule("USB_C_DATA", p, a).hasVerifiedTechnicalEvidence()).isTrue();
        assertThat(rule("USB_C_PD", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        assertThat(rule("USB_C_DOCK", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        a.replaceTechnicalSpecs(List.of(spec("CABLE_CONNECTORS", "USB-C - Lightning", null), spec("DATA_TRANSFER_SUPPORTED", "Có", null)));
        assertThat(rule("USB_C_DATA", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        a.replaceTechnicalSpecs(List.of(spec("CABLE_CONNECTORS", "USB-C - USB-C", null)));
        assertThat(rule("USB_C_DATA", p, a).hasVerifiedTechnicalEvidence()).isFalse();
        p.replaceTechnicalSpecs(List.of(new TechnicalSpec(1,"USB_DATA_CONNECTOR","USB-C",null,"TECHZONE_TGDD_V1",AT,false)));
        assertThat(rule("USB_C_DATA", p, a).hasVerifiedTechnicalEvidence()).isFalse();
    }

    @Test void basicPhoneChargingRequiresReviewedFiveVoltOutputAndNeverAppliesToLaptopPorts() {
        var p = new ProductVariant(1, "PHONE", "Phone", BigDecimal.TEN, null, 12,
                new Smartphone(1, "Phone", "Test", "Smartphone", "", null, true));
        p.replaceTechnicalSpecs(List.of(spec("CONNECTOR", "Type-C", null), spec("CHARGING_WIRED", "120", "W")));
        var a = accessory(2,"Charger",spec("CONNECTOR","USB-C",null),spec("POWER_DELIVERY","25","W"),spec("BASIC_OUTPUT_VOLTAGE","5","V"));
        assertThat(rule("USB_C_BASIC_CHARGER",p,a).hasVerifiedTechnicalEvidence()).isTrue();
        assertThat(rule("USB_C_CHARGER",p,a).hasVerifiedTechnicalEvidence()).isFalse();
        assertThat(rule("USB_C_BASIC_CHARGER",variant(1,spec("CONNECTOR","USB-C",null)),a).hasVerifiedTechnicalEvidence()).isFalse();
        a.replaceTechnicalSpecs(List.of(spec("CONNECTOR","USB-C",null),spec("POWER_DELIVERY","25","W"),spec("BASIC_OUTPUT_VOLTAGE","9","V")));
        assertThat(rule("USB_C_BASIC_CHARGER",p,a).hasVerifiedTechnicalEvidence()).isFalse();
    }

    private static ProductVariant accessory(long id, String type, TechnicalSpec... facts) {
        var v = new ProductVariant(id,"ACCESSORY-"+id,"Accessory",BigDecimal.TEN,null,12,
                new MobileAccessory(id,"Accessory","Test","MobileAccessory","",null,true,type,List.of()));
        v.replaceTechnicalSpecs(List.of(facts));return v;
    }

    private static ProductVariant variant(long id, TechnicalSpec... facts) {
        var v = new ProductVariant(id, "SKU-" + id, "Fixture", BigDecimal.TEN, null, 12,
                new Computer(id, "Fixture", "Test", "Computer", "", null, true));
        v.replaceTechnicalSpecs(List.of(facts));
        return v;
    }

    private static TechnicalSpec spec(String key, String value, String unit) {
        return new TechnicalSpec(1, key, value, unit, "Reviewed test evidence", AT, true);
    }

    private static CompatibilityRule rule(String type, ProductVariant p, ProductVariant a) {
        return new CompatibilityRule(1, true, type, "Reviewed pair", AT, p, a);
    }
}
