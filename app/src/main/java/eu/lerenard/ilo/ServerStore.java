package eu.lerenard.ilo;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Profils des serveurs : {@code SharedPreferences} privé {@code ilo_servers}, JSON, mots de passe
 * chiffrés par {@link SecretStore}. Les objets renvoyés sont des copies.
 */
public final class ServerStore {
    private static final String TAG = "ServerStore";
    private static final String PREFS = "ilo_servers";
    private static final String KEY = "servers";

    private final SharedPreferences prefs;
    private final SecretStore secrets = new SecretStore();
    private final List<IloServer> servers = new ArrayList<>();

    public ServerStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public synchronized List<IloServer> all() {
        List<IloServer> out = new ArrayList<>(servers.size());
        for (IloServer s : servers) {
            out.add(copy(s));
        }
        return out;
    }

    public synchronized IloServer get(String id) {
        for (IloServer s : servers) {
            if (s.id.equals(id)) {
                return copy(s);
            }
        }
        return null;
    }

    /** Ajoute (id nul) ou remplace un profil. Attribue un identifiant si nécessaire. */
    public synchronized void save(IloServer server) {
        IloServer c = copy(server);
        if (c.id == null) {
            c.id = UUID.randomUUID().toString();
            server.id = c.id;
        }
        for (int i = 0; i < servers.size(); i++) {
            if (servers.get(i).id.equals(c.id)) {
                servers.set(i, c);
                persist();
                return;
            }
        }
        servers.add(c);
        persist();
    }

    public synchronized void delete(String id) {
        for (int i = 0; i < servers.size(); i++) {
            if (servers.get(i).id.equals(id)) {
                servers.remove(i);
                persist();
                return;
            }
        }
    }

    private void load() {
        String json = prefs.getString(KEY, null);
        if (json == null) {
            return;
        }
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                IloServer s = new IloServer();
                s.id = o.getString("id");
                s.name = o.optString("name", "");
                s.host = o.optString("host", "");
                s.user = o.optString("user", "");
                s.pinnedCertSha256 = o.isNull("pin") ? null : o.optString("pin", null);
                String gen = o.optString("generation", "");
                s.generation = gen.isEmpty() ? null : Generation.valueOf(gen);
                s.password = "";
                String enc = o.optString("password", "");
                if (!enc.isEmpty()) {
                    try {
                        s.password = secrets.decrypt(enc);
                    } catch (GeneralSecurityException e) {
                        // Clé du Keystore perdue : le mot de passe doit être ressaisi.
                        Log.w(TAG, "Mot de passe illisible pour un profil", e);
                    }
                }
                servers.add(s);
            }
        } catch (JSONException | IllegalArgumentException e) {
            Log.e(TAG, "Profils illisibles", e);
        }
    }

    private void persist() {
        JSONArray arr = new JSONArray();
        try {
            for (IloServer s : servers) {
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("name", s.name);
                o.put("host", s.host);
                o.put("user", s.user);
                o.put("password", s.password == null || s.password.isEmpty()
                        ? "" : secrets.encrypt(s.password));
                o.put("pin", s.pinnedCertSha256 == null ? JSONObject.NULL : s.pinnedCertSha256);
                o.put("generation", s.generation == null ? "" : s.generation.name());
                arr.put(o);
            }
        } catch (JSONException | GeneralSecurityException e) {
            throw new IllegalStateException("Enregistrement des profils impossible", e);
        }
        prefs.edit().putString(KEY, arr.toString()).apply();
    }

    private static IloServer copy(IloServer s) {
        IloServer c = new IloServer();
        c.id = s.id;
        c.name = s.name;
        c.host = s.host;
        c.user = s.user;
        c.password = s.password;
        c.pinnedCertSha256 = s.pinnedCertSha256;
        c.generation = s.generation;
        return c;
    }
}
