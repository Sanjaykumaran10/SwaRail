package dev.swarail.train;

import jakarta.persistence.*;

@Entity
@Table(name = "trains")
public class Train {
    @Id
    @Column(length = 8)
    private String number;
    @Column(nullable = false, length = 120)
    private String name;
    @Column(nullable = false, length = 30)
    private String type;
    @Column(nullable = false)
    private int seatCapacity;

    protected Train() {}
}
