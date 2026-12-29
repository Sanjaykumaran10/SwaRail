-- Disposable CI/lab only; never run on live railway data.
INSERT INTO trains (number,name,type,seat_capacity)
VALUES ('LAB001','Four-seat concurrency fixture','Demo',4);
INSERT INTO route_stops (train_number,station_code,stop_order,arrival_minute,departure_minute)
VALUES ('LAB001','SMVB',1,NULL,390), ('LAB001','TUP',2,745,NULL);
