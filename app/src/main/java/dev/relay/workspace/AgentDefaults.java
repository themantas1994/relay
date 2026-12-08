package dev.relay.workspace;

import org.json.JSONException;
import org.json.JSONObject;

final class AgentDefaults {
    static final String EFFORT = "low";

    static String model(int provider) {
        return provider == 0 ? "gpt-6.2-sol" : "claude-sonnet-5-5";
    }

    static JSONObject apply(JSONObject profile, int provider) throws JSONException {
        if (profile.optString("model").trim().isEmpty()) profile.put("model",model(provider));
        if (profile.optString("effort").trim().isEmpty()) profile.put("effort",EFFORT);
        return profile;
    }
}
