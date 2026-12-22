package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Element;

/**
 * Réglages réseau de l'iLO ({@code GET_NETWORK_SETTINGS}). Les booléens sont {@code null} quand la
 * balise manque. Différences gérées : le VLAN est {@code <VLAN ENABLED="N"/>} chez l'iLO 2 et
 * {@code <VLAN_ENABLED VALUE="N"/>} chez l'iLO 3 ; SNTP, fuseau et IPv6 n'existent que chez l'iLO 3.
 * Tout élément non listé ici reste accessible par {@link #all()}.
 */
public final class NetworkSettings {

    /** Route statique IPv4. */
    public static final class Route {
        private final String destination;
        private final String mask;
        private final String gateway;

        Route(String destination, String mask, String gateway) {
            this.destination = destination;
            this.mask = mask;
            this.gateway = gateway;
        }

        public String destination() {
            return destination;
        }

        /** Masque, chaîne vide si l'iLO ne le renvoie pas (iLO 2). */
        public String mask() {
            return mask;
        }

        public String gateway() {
            return gateway;
        }
    }

    /** Adresse IPv6 (iLO 3). */
    public static final class Ipv6Address {
        private final String address;
        private final int prefixLength;
        private final String source;
        private final String status;

        Ipv6Address(String address, int prefixLength, String source, String status) {
            this.address = address;
            this.prefixLength = prefixLength;
            this.source = source;
            this.status = status;
        }

        public String address() {
            return address;
        }

        public int prefixLength() {
            return prefixLength;
        }

        /** {@code STATIC} ou {@code SLAAC}. */
        public String source() {
            return source;
        }

        /** {@code ACTIVE}, {@code PENDING}… */
        public String status() {
            return status;
        }
    }

    private final ValueMap map;
    private final List<Route> routes;
    private final List<Ipv6Address> ipv6;

    private NetworkSettings(ValueMap map, List<Route> routes, List<Ipv6Address> ipv6) {
        this.map = map;
        this.routes = Collections.unmodifiableList(routes);
        this.ipv6 = Collections.unmodifiableList(ipv6);
    }

    public Boolean nicEnabled() {
        return map.bool("ENABLE_NIC");
    }

    /** Vrai si l'iLO utilise le port réseau partagé avec l'hôte plutôt que la NIC dédiée. */
    public Boolean sharedNetworkPort() {
        return map.bool("SHARED_NETWORK_PORT");
    }

    /** VLAN activé, quelle que soit la forme (iLO 2 ou iLO 3). */
    public Boolean vlanEnabled() {
        Boolean b = map.bool("VLAN_ENABLED");
        if (b != null) {
            return b;
        }
        ValueMap.Entry e = map.entry("VLAN");
        return e == null ? null : Xml.bool(e.attribute("ENABLED"));
    }

    public Integer vlanId() {
        return map.integer("VLAN_ID");
    }

    public Boolean speedAutoselect() {
        return map.bool("SPEED_AUTOSELECT");
    }

    /** Vitesse ({@code 10}, {@code 100}, {@code Automatic}…). */
    public String nicSpeed() {
        return map.get("NIC_SPEED");
    }

    /** {@code Y}, {@code N} ou {@code Automatic} : valeur brute. */
    public String fullDuplex() {
        return map.get("FULL_DUPLEX");
    }

    public Boolean dhcpEnabled() {
        return map.bool("DHCP_ENABLE");
    }

    public Boolean dhcpGateway() {
        return map.bool("DHCP_GATEWAY");
    }

    public Boolean dhcpDnsServer() {
        return map.bool("DHCP_DNS_SERVER");
    }

    public Boolean dhcpWinsServer() {
        return map.bool("DHCP_WINS_SERVER");
    }

    public Boolean dhcpStaticRoute() {
        return map.bool("DHCP_STATIC_ROUTE");
    }

    public Boolean dhcpDomainName() {
        return map.bool("DHCP_DOMAIN_NAME");
    }

    /** SNTP fourni par DHCP (iLO 3 seulement). */
    public Boolean dhcpSntp() {
        return map.bool("DHCP_SNTP_SETTINGS");
    }

    public Boolean registerWins() {
        return map.bool("REG_WINS_SERVER");
    }

    public Boolean registerDdns() {
        return map.bool("REG_DDNS_SERVER");
    }

    public Boolean pingGateway() {
        return map.bool("PING_GATEWAY");
    }

    public String macAddress() {
        return map.get("MAC_ADDRESS");
    }

    public String ipAddress() {
        return map.get("IP_ADDRESS");
    }

    public String subnetMask() {
        return map.get("SUBNET_MASK");
    }

    public String gateway() {
        return map.get("GATEWAY_IP_ADDRESS");
    }

    public String dnsName() {
        return map.get("DNS_NAME");
    }

    public String domainName() {
        return map.get("DOMAIN_NAME");
    }

    public String primaryDns() {
        return map.get("PRIM_DNS_SERVER");
    }

    public String secondaryDns() {
        return map.get("SEC_DNS_SERVER");
    }

    public String tertiaryDns() {
        return map.get("TER_DNS_SERVER");
    }

    public String primaryWins() {
        return map.get("PRIM_WINS_SERVER");
    }

    public String secondaryWins() {
        return map.get("SEC_WINS_SERVER");
    }

    public String sntpServer1() {
        return map.get("SNTP_SERVER1");
    }

    public String sntpServer2() {
        return map.get("SNTP_SERVER2");
    }

    public String timezone() {
        return map.get("TIMEZONE");
    }

    /** Routes statiques IPv4 {@code STATIC_ROUTE_1..3}. */
    public List<Route> staticRoutes() {
        return routes;
    }

    /** Adresses IPv6 (vide chez l'iLO 2). */
    public List<Ipv6Address> ipv6Addresses() {
        return ipv6;
    }

    /** Tous les éléments {@code NOM → VALUE} reçus, y compris ceux sans accesseur dédié. */
    public Map<String, String> all() {
        return map.values();
    }

    public static NetworkSettings parse(RibclResult r) throws CommandFailedException {
        Element root = Xml.require(r, "GET_NETWORK_SETTINGS");
        ValueMap map = ValueMap.of(root);
        List<Route> routes = new ArrayList<>();
        List<Ipv6Address> v6 = new ArrayList<>();
        for (ValueMap.Entry e : map.entries()) {
            if (e.tag().startsWith("STATIC_ROUTE_")) {
                routes.add(new Route(nz(e.attribute("DEST")), nz(e.attribute("MASK")), nz(e.attribute("GATEWAY"))));
            } else if (e.tag().equals("IPV6_ADDRESS")) {
                Integer p = Xml.integer(e.attribute("PREFIXLEN"));
                v6.add(new Ipv6Address(nz(e.attribute("VALUE")), p == null ? 0 : p, nz(e.attribute("ADDR_SOURCE")),
                        nz(e.attribute("ADDR_STATUS"))));
            }
        }
        return new NetworkSettings(map, routes, v6);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
