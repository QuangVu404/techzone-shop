package techzone.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import techzone.domain.catalog.*;

/** Shared joined-subtype read mapping used by catalog, cart and order aggregates. */
final class ProductJdbcMapper {
    private static final ObjectMapper JSON = new ObjectMapper();
    private ProductJdbcMapper() { }

    static String columns(String computer, String phone, String peripheral, String accessory) {
        return computer + ".computer_type, " + computer + ".form_factor as computer_form_factor, "
                + computer + ".is_workstation, " + phone + ".operating_system_family, "
                + phone + ".form_factor as phone_form_factor, " + phone + ".biometric_methods, "
                + phone + ".ip_rating, " + peripheral + ".peripheral_type, " + peripheral
                + ".connection_types, " + accessory + ".accessory_type, " + accessory + ".materials, ";
    }

    static Product map(ResultSet row) throws SQLException {
        long id = row.getLong("product_id");
        String name=row.getString("product_name"), brand=row.getString("brand_name"), category=row.getString("category"),
                description=row.getString("description"), image=row.getString("image_url");
        boolean active=row.getBoolean("is_active");
        String type=row.getString("product_type");
        if (type == null) throw new DataIntegrityViolationException("Product " + id + " has no joined subtype row");
        return switch (type) {
            case "COMPUTER" -> new Computer(id,name,brand,category,description,image,active,
                    row.getString("computer_type"),row.getString("computer_form_factor"),row.getBoolean("is_workstation"));
            case "SMARTPHONE" -> new Smartphone(id,name,brand,category,description,image,active,
                    row.getString("operating_system_family"),row.getString("phone_form_factor"),strings(row,"biometric_methods"),row.getString("ip_rating"));
            case "PERIPHERAL" -> new Peripheral(id,name,brand,category,description,image,active,
                    row.getString("peripheral_type"),strings(row,"connection_types"));
            case "MOBILE_ACCESSORY" -> new MobileAccessory(id,name,brand,category,description,image,active,
                    row.getString("accessory_type"),strings(row,"materials"));
            default -> throw new DataIntegrityViolationException("Unsupported product subtype " + type);
        };
    }

    private static List<String> strings(ResultSet row, String column) throws SQLException {
        String value=row.getString(column);
        if (value == null) return null;
        try { return JSON.readValue(value,new TypeReference<List<String>>() { }); }
        catch (JsonProcessingException invalid) { throw new DataIntegrityViolationException("Invalid subtype JSON array: " + column,invalid); }
    }
}
