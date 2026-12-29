package dev.swarail.station;

import jakarta.persistence.*;

@Entity
@Table(name = "stations")
public class Station {
    @Id
    @Column(length = 8)
    private String code;
    @Column(nullable = false, length = 100)
    private String name;
    @Column(nullable = false, length = 80)
    private String city;

    protected Station() {}

    public String getCode() { return code; }
    public String getName() { return name; }
    public String getCity() { return city; }
}
