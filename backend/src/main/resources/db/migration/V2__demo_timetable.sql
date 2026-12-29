-- Fictional services and times for testing; not authoritative railway schedules.
INSERT INTO stations (code, name, city) VALUES
('SMVB','Sir M. Visvesvaraya Terminal','Bengaluru'),
('KJM','Krishnarajapuram','Bengaluru'),
('BWT','Bangarapet Junction','Bangarapet'),
('JTJ','Jolarpettai Junction','Jolarpettai'),
('SA','Salem Junction','Salem'),
('ED','Erode Junction','Erode'),
('TUP','Tiruppur','Tiruppur'),
('CBE','Coimbatore Junction','Coimbatore'),
('KPD','Katpadi Junction','Vellore'),
('MAS','Chennai Central','Chennai'),
('PGT','Palakkad Junction','Palakkad'),
('ERS','Ernakulam Junction','Kochi');
INSERT INTO trains (number, name, type, seat_capacity) VALUES
('SR101','Kongu Morning','Intercity',420),
('SR103','Western Hills','Express',504),
('SR105','Cauvery Night','Overnight',432),
('SR102','Kongu Return','Intercity',420),
('SR201','Coastal Sunrise','Express',480),
('SR202','Coastal Return','Express',480),
('SR301','Coromandel Link','Intercity',480),
('SR302','Coromandel Return','Intercity',480);
INSERT INTO route_stops (train_number,station_code,stop_order,arrival_minute,departure_minute) VALUES
('SR101','SMVB',1,NULL,390),('SR101','KJM',2,405,408),('SR101','BWT',3,452,454),('SR101','JTJ',4,525,530),('SR101','SA',5,625,630),('SR101','ED',6,690,695),('SR101','TUP',7,743,746),('SR101','CBE',8,795,NULL),
('SR103','SMVB',1,NULL,770),('SR103','KJM',2,785,788),('SR103','BWT',3,830,832),('SR103','JTJ',4,899,905),('SR103','SA',5,1005,1010),('SR103','ED',6,1062,1067),('SR103','TUP',7,1110,1113),('SR103','CBE',8,1164,NULL),
('SR105','SMVB',1,NULL,1320),('SR105','KJM',2,1335,1338),('SR105','JTJ',3,1458,1463),('SR105','SA',4,1555,1560),('SR105','ED',5,1625,1630),('SR105','TUP',6,1680,1683),('SR105','CBE',7,1740,NULL),
('SR102','CBE',1,NULL,480),('SR102','TUP',2,529,532),('SR102','ED',3,581,585),('SR102','SA',4,650,655),('SR102','JTJ',5,750,755),('SR102','BWT',6,823,825),('SR102','KJM',7,870,873),('SR102','SMVB',8,889,NULL),
('SR201','CBE',1,NULL,420),('SR201','PGT',2,490,495),('SR201','ERS',3,640,NULL),
('SR202','ERS',1,NULL,920),('SR202','PGT',2,1065,1070),('SR202','CBE',3,1145,NULL),
('SR301','SMVB',1,NULL,540),('SR301','KJM',2,555,558),('SR301','BWT',3,600,602),('SR301','JTJ',4,675,680),('SR301','KPD',5,735,740),('SR301','MAS',6,875,NULL),
('SR302','MAS',1,NULL,990),('SR302','KPD',2,1120,1125),('SR302','JTJ',3,1190,1195),('SR302','BWT',4,1265,1267),('SR302','KJM',5,1305,1308),('SR302','SMVB',6,1325,NULL);
