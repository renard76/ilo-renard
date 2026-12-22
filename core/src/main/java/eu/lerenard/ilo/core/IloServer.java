package eu.lerenard.ilo.core;

/** Profil d'un serveur iLO. Classe de données mutable, sans logique. */
public class IloServer {
    public String id;
    public String name;
    public String host;
    public String user;
    public String password;
    /** Empreinte SHA-256 (hexadécimal minuscule) du certificat épinglé, ou null. */
    public String pinnedCertSha256;
    public Generation generation;
}
