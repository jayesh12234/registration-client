package registrationtest.api;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.json.JSONObject;

import io.restassured.RestAssured;
import io.restassured.response.Response;
import registrationtest.utility.PropertiesUtil;

/**
 * Waits until registration processor has finished a new packet, then reads the UIN issued for that RID.
 */
public final class ProcessedUinClient {

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(ProcessedUinClient.class);

    private ProcessedUinClient() {
    }

    /** Polls registration processor until the RID is PROCESSED, REJECTED, or FAILED. */
    public static String waitForProcessed(String regId, long timeoutSeconds) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000;
        String status = "NOT_FOUND";
        while (true) {
            status = findRegistrationStatus(regId);
            if (status.startsWith("PROCESSED")) {
                logger.info("Registration {} finished as {}", regId, status);
                return status;
            }
            if (status.startsWith("REJECTED") || status.startsWith("FAILED")) {
                throw new IllegalStateException("Registration " + regId + " finished as " + status);
            }
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException("Registration " + regId + " was not processed within "
                        + timeoutSeconds + " s. Last status: " + status);
            }
            logger.info("Waiting for {} to be processed. Status: {}", regId, status);
            Thread.sleep(15_000);
        }
    }

    public static String waitForUin(String regId, long timeoutSeconds) throws Exception {
        waitForProcessed(regId, timeoutSeconds);
        String uin = findUin(regId);
        if (uin == null || uin.isBlank() || !uin.chars().allMatch(Character::isDigit)) {
            throw new IllegalStateException("No UIN for processed registration " + regId + ". Identity response: " + uin);
        }
        logger.info("UIN {} issued for {}", uin, regId);
        return uin;
    }

    private static String findRegistrationStatus(String regId) {
        String sql = "select status_code, reg_stage_name from regprc.registration where reg_id = ?";
        try (Connection c = DriverManager.getConnection(PropertiesUtil.getKeyValue("regprc.db.url"),
                PropertiesUtil.getKeyValue("regprc.db.user"), PropertiesUtil.getKeyValue("postgres-password"))) {
            c.setReadOnly(true);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, regId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return "NOT_FOUND";
                    }
                    String stage = rs.getString(2);
                    return rs.getString(1) + (stage == null || stage.isBlank() ? "" : " at " + stage);
                }
            }
        } catch (SQLException | java.io.IOException e) {
            logger.info("Could not read registration status for {}: {}", regId, e.getMessage());
            return "UNKNOWN";
        }
    }

    private static String findUin(String regId) throws Exception {
        String base = PropertiesUtil.getKeyValue("setup.admin.baseUrl");
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        MasterdataAdminClient client = MasterdataAdminClient.login(base,
                PropertiesUtil.getKeyValue("setup.admin.appId"),
                PropertiesUtil.getKeyValue("setup.admin.clientId"),
                PropertiesUtil.getKeyValue("mosip_admin_client_secret"),
                PropertiesUtil.getKeyValue("setup.admin.userName"),
                PropertiesUtil.getKeyValue("setup.admin.password"),
                "eng");
        Response response = client.authorizedGet(base + "/idrepository/v1/identity/idvid/" + regId);
        JSONObject json = new JSONObject(response.getBody().asString());
        JSONObject body = json.optJSONObject("response");
        if (body == null) {
            throw new IllegalStateException("Identity lookup failed for " + regId + ": " + json.opt("errors"));
        }
        Object identity = body.opt("identity");
        JSONObject identityJson = identity instanceof JSONObject ? (JSONObject) identity
                : new JSONObject(String.valueOf(identity));
        if (identityJson.has("UIN")) {
            return String.valueOf(identityJson.get("UIN"));
        }
        return identityJson.optString("uin", "");
    }
}
