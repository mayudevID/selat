-- Deterministic local development fixtures only. Never use as production inventory.
insert into public.manufacturers (id, name, slug, is_active) values
  ('10000000-0000-4000-8000-000000000001','Toyota','toyota',true),
  ('10000000-0000-4000-8000-000000000002','Honda','honda',true),
  ('10000000-0000-4000-8000-000000000003','Daihatsu','daihatsu',true),
  ('10000000-0000-4000-8000-000000000004','Mitsubishi','mitsubishi',true),
  ('10000000-0000-4000-8000-000000000005','Suzuki','suzuki',true),
  ('10000000-0000-4000-8000-000000000006','Manufacturer nonaktif','fixture-inactive-manufacturer',false)
on conflict (id) do update set name=excluded.name, slug=excluded.slug, is_active=excluded.is_active;

insert into public.rental_locations (id,name,address,city,province,postal_code,latitude,longitude,timezone,is_active) values
  ('20000000-0000-4000-8000-000000000001','Selat Jakarta Selatan','Jl. Contoh No. 1','Jakarta Selatan','DKI Jakarta','12190',-6.2615,106.8106,'Asia/Jakarta',true),
  ('20000000-0000-4000-8000-000000000002','Selat Bandung','Jl. Contoh No. 2','Bandung','Jawa Barat','40115',-6.9175,107.6191,'Asia/Jakarta',true),
  ('20000000-0000-4000-8000-000000000003','Selat Surabaya (nonaktif)','Jl. Contoh No. 3','Surabaya','Jawa Timur','60271',-7.2575,112.7521,'Asia/Jakarta',false)
on conflict (id) do update set name=excluded.name,address=excluded.address,city=excluded.city,province=excluded.province,
  postal_code=excluded.postal_code,latitude=excluded.latitude,longitude=excluded.longitude,timezone=excluded.timezone,is_active=excluded.is_active;

insert into public.cars (id,manufacturer_id,name,slug,vehicle_type,production_year,transmission,fuel_type,seating_capacity,daily_rate,description,is_active) values
  ('30000000-0000-4000-8000-000000000001','10000000-0000-4000-8000-000000000001','Avanza','toyota-avanza','mpv',2024,'automatic','gasoline',7,450000,'MPV keluarga berkapasitas tujuh orang dengan transmisi otomatis dan mesin bensin. Pilihan praktis untuk aktivitas harian, perjalanan bersama keluarga, dan wisata antarkota. Foto referensi model, bukan foto unit rental. Foto: Alex Neman / Wikimedia Commons (CC BY-SA 4.0).',true),
  ('30000000-0000-4000-8000-000000000002','10000000-0000-4000-8000-000000000001','Innova','toyota-innova','mpv',2023,'automatic','diesel',7,850000,'MPV tujuh penumpang bermesin diesel dengan transmisi otomatis. Cocok untuk perjalanan bisnis, liburan keluarga, dan perjalanan antarkota yang membutuhkan ruang kabin lebih lega. Foto referensi model, bukan foto unit rental. Foto: Candramawa99 / Wikimedia Commons (CC0 1.0).',true),
  ('30000000-0000-4000-8000-000000000003','10000000-0000-4000-8000-000000000002','Brio','honda-brio','hatchback',2024,'cvt','gasoline',5,350000,'Hatchback kompak berkapasitas lima orang dengan transmisi CVT dan mesin bensin. Dimensi ringkas menjadikannya pilihan praktis untuk mobilitas perkotaan, berbelanja, dan perjalanan singkat. Foto referensi model, bukan foto unit rental. Foto: Alex Neman / Wikimedia Commons (CC BY-SA 4.0).',true),
  ('30000000-0000-4000-8000-000000000004','10000000-0000-4000-8000-000000000002','HR-V','honda-hr-v','suv',2023,'cvt','gasoline',5,700000,'SUV kompak berkapasitas lima orang dengan transmisi CVT dan mesin bensin. Pilihan untuk perjalanan harian, kunjungan bisnis, atau liburan akhir pekan bersama keluarga kecil. Foto referensi model, bukan foto unit rental. Foto: Andra Febrian / Wikimedia Commons (CC BY-SA 4.0).',true),
  ('30000000-0000-4000-8000-000000000005','10000000-0000-4000-8000-000000000003','Xenia','daihatsu-xenia','mpv',2022,'automatic','gasoline',7,400000,'MPV serbaguna berkapasitas tujuh orang dengan transmisi otomatis dan mesin bensin. Sesuai untuk perjalanan keluarga, aktivitas kelompok kecil, serta kebutuhan transportasi harian. Foto referensi model, bukan foto unit rental. Foto: オーバードライブ83 / Wikimedia Commons (CC BY-SA 4.0).',true),
  ('30000000-0000-4000-8000-000000000006','10000000-0000-4000-8000-000000000004','Xpander','mitsubishi-xpander','mpv',2024,'automatic','gasoline',7,600000,'MPV tujuh penumpang dengan desain eksterior modern, transmisi otomatis, dan mesin bensin. Pilihan untuk liburan keluarga, perjalanan bersama rekan kerja, dan perjalanan antarkota. Foto referensi model, bukan foto unit rental. Foto: Alex Neman / Wikimedia Commons (CC BY-SA 4.0).',true),
  ('30000000-0000-4000-8000-000000000007','10000000-0000-4000-8000-000000000005','Ertiga','suzuki-ertiga','mpv',2021,'automatic','gasoline',7,425000,'MPV berkapasitas tujuh orang dengan transmisi otomatis dan mesin bensin. Tata ruang tiga baris tempat duduk cocok untuk kebutuhan keluarga, aktivitas harian, dan perjalanan wisata. Foto referensi model, bukan foto unit rental. Foto: オーバードライブ83 / Wikimedia Commons (CC BY-SA 4.0).',true),
  ('30000000-0000-4000-8000-000000000008','10000000-0000-4000-8000-000000000003','Model nonaktif','fixture-nonaktif','mpv',2020,'manual','gasoline',7,300000,'Fixture untuk policy katalog.',false),
  ('30000000-0000-4000-8000-000000000009','10000000-0000-4000-8000-000000000006','Model merek nonaktif','fixture-inactive-maker-car','mpv',2020,'manual','gasoline',7,300000,'Fixture aktif dengan manufacturer nonaktif.',true)
on conflict (id) do update set manufacturer_id=excluded.manufacturer_id,name=excluded.name,slug=excluded.slug,
  vehicle_type=excluded.vehicle_type,production_year=excluded.production_year,transmission=excluded.transmission,
  fuel_type=excluded.fuel_type,seating_capacity=excluded.seating_capacity,daily_rate=excluded.daily_rate,
  description=excluded.description,is_active=excluded.is_active;

insert into public.car_units (id,car_id,rental_location_id,unit_code,registration_number,operational_status) values
  ('40000000-0000-4000-8000-000000000001','30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001','JKT-AVZ-001',null,'active'),
  ('40000000-0000-4000-8000-000000000002','30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000001','JKT-AVZ-002',null,'active'),
  ('40000000-0000-4000-8000-000000000003','30000000-0000-4000-8000-000000000001','20000000-0000-4000-8000-000000000002','BDG-AVZ-001',null,'active'),
  ('40000000-0000-4000-8000-000000000004','30000000-0000-4000-8000-000000000002','20000000-0000-4000-8000-000000000001','JKT-INN-001',null,'maintenance'),
  ('40000000-0000-4000-8000-000000000005','30000000-0000-4000-8000-000000000003','20000000-0000-4000-8000-000000000002','BDG-BRI-001',null,'active'),
  ('40000000-0000-4000-8000-000000000006','30000000-0000-4000-8000-000000000006','20000000-0000-4000-8000-000000000001','JKT-XPD-001',null,'inactive')
on conflict (id) do update set car_id=excluded.car_id,rental_location_id=excluded.rental_location_id,
  unit_code=excluded.unit_code,registration_number=excluded.registration_number,operational_status=excluded.operational_status;

-- Demo photos are published only after actual Storage upload by scripts/bootstrap_demo_catalog.py.
-- Never seed storage.objects or dangling car_images metadata.
