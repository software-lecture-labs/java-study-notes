---
id: SC-0011
title: Persistence Boundary, JDBC ve Flyway
category: Persistence & Data Access
tags:
  - persistence-boundary
  - jdbc
  - flyway
  - migration
  - reconstitution
  - transaction-boundary
  - repository-pattern
related_chapters:
  - java-chapter-12.md
---

# Persistence Boundary, JDBC ve Flyway

- **Category:** Persistence & Data Access
- **Tags:** `persistence-boundary` `jdbc` `flyway` `migration` `reconstitution` `transaction-boundary` `repository-pattern`

---

## Hikaye

[Strategy, Specification, Repository ve Mapper desenlerini incelediğimiz hikayede](SC-0007-strategy-specification-repository-ve-mapper.md) `OrderRepository` arayüzünü tanımlayıp arkasını bellekte (`InMemoryOrderRepository`) çalıştırmıştık. Ancak bu yapı gerçeği bir noktada gizler. Uygulama kapanınca tüm veriler uçar ve bellekteki referanslar yüzünden `OrderService` içinden `orders.save(order)` satırını silsek dahi testler başarılı olmaya devam eder.

Gerçek bir veritabanına *(ör. PostgreSQL)* geçtiğimizde ise üç temel problemle yüzleşiriz;

1. **Şema *(schema)* Yönetimi:** `customers`, `orders`, `order_lines` tablolarını geliştirici bilgisayarında elle oluşturmak sürdürülebilir değildir. Her ortamda *(local, test, production)* şemanın aynı sırayla ve versiyonlu kurulması gerekir. Bunu **Flyway** ile versiyonlanmış SQL betikleri (`V1__create_sales_tables.sql`) yazarak çözebiliriz.
2. **Aggregate ve Transaction Sınırı:** `Order` ve onun `OrderLine` satırları iki ayrı tabloda yaşar ama **tek bir Aggregate** tarafından oluşturulur. `JdbcOrderRepository.save(order)` metodu `orders` tablosunu güncelleyip `order_lines` satırlarını yazarken tek bir JDBC transaction'ı (`setAutoCommit(false)` -> `commit()` / `rollback()`) içinde çalışır, ya hepsi kaydedilir ya da hiçbiri.
3. **Yeniden Oluşturma *(Reconstitution)*:** Veritabanından `SHIPPED` durumunda bir sipariş okuduğumuzda onu `new Order(...)` + `addLine(...)` + `confirm()` + `ship(...)` adımlarıyla baştan yürütürsek hem gereksiz validasyonlar çalışır hem de [Domain Events hikayesinde](SC-0010-domain-events-ve-observer-deseni.md) gördüğümüz olaylar yeniden üretilir. Bunun yerine, sadece persistence sınırının kullanacağı `Order.reconstitute(...)` metoduyla nesneyi olay üretmeden olduğu gibi belleğe geri alabiliriz.

### Repoda Nerede?

* `week12-jdbc-and-flyway` içinde:
  * `sales/src/main/resources/db/migration/sales/`: `V1__create_sales_tables.sql` (`customers`, `order_statuses`, `orders`, `order_lines`) ve `V2__create_order_id_sequence.sql` Flyway migration dosyaları yer alır.
  * `JdbcOrderRepository`: `DataSource` üzerinden bağlantı açar, `save(Order)` metodunda `orders` ve `order_lines` tablolarını tek bir transaction içinde yazar.
  * `JdbcOrderIdGenerator`: Bellek içi sayaç yerine PostgreSQL sequence (`nextval`) kullanarak uygulama yeniden başlasa bile çakışmayan sipariş ID'leri üretir.
  * `Order.reconstitute(...)`: Veritabanından okunan satırları durum makinesini veya `pendingEvents` listesini tetiklemeden `Order` nesnesine dönüştürür.
  * `OrderRepository` kontrat testleri, hem `InMemoryOrderRepository` hem de `JdbcOrderRepository` için aynı davranışın sağlandığını doğrular.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Şeffaf Persistence Boundary:** `OrderService` ve `Order` sınıfları veritabanının varlığından bile haberdar değildir. `InMemoryOrderRepository`'den `JdbcOrderRepository`'ye geçiş yalnızca `Composition Root` üzerinden yapılır.
- **Tekrarlanabilir Veritabanı Şeması *(Flyway)*:** Her ortamda hangi SQL script'lerinin çalıştığı `flyway_schema_history` tablosunda takip edilebilir. "Benim bilgisayarımda o sütun vardı" sorunları biter.
- **Tam SQL ve Performans Kontrolü *(Saf JDBC)*:** ORM araçlarının *(JPA/Hibernate)* arkada ürettiği beklenmedik sorgular veya N+1 problemleri olmadan tam olarak istediğimiz SQL ifadeleri çalışır.
- **Sözleşme Eşitliği:** `OrderRepository` arayüzüne yazılan ortak testler sayesinde bellek içi ve veritabanı implementasyonlarının aynı semantiğe uyduğu garanti altına alınır.

### Eksileri *(Cons)*
- **El İşçiliği *(Boilerplate)*:** Her yeni alan eklendiğinde `INSERT`, `UPDATE`, `ResultSet` okuma kodlarını ve SQL migration dosyalarını elle güncellemek gerekebilir.
- **Manuel Transaction Yönetimi:** Saf JDBC'de `setAutoCommit(false)`, `commit()`, `rollback()` bloklarını her repository metodunda dikkatle yazmak gerekir. Çünkü birden fazla repository'yi tek transaction'da birleştirmek kolay değildir *(bu yüzden Bölüm 14'te JTA kullanımına geçiliyor)*.
- **In-Memory Specification Sınırı:** `findAll(Specification<Order>)` saf JDBC tarafında, kullanılan SQL ifadesine `WHERE` kriteri eklenmezse tüm satırların belleğe çekilip filtrelenmesi gerekir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Veritabanından Okurken İş Akışını Tekrar Çalıştırmak:** `ResultSet` içinden gelen `SHIPPED` bir siparişi `confirm()` ve `ship()` metotlarını çağırarak kurmaya çalışmak. Bu durumda hem geçmiş tarihli siparişlerde tarih/stok kurallarına takılınır hem de sahte `OrderShipped` olayları üretilir.
- **Çalıştırılmış Flyway Migration Dosyasını Düzenlemek:** Veritabanında bir kez uygulanmış olan `V1__...sql` dosyasını sonradan değiştirmek, Flyway'in checksum doğrulamasını bozar ve uygulamayı ayağa kalkamaz hale getirebilir. Yeni değişiklikler her zaman `V3__...sql` gibi sürümün artırıldığı bir migration dosyası ile yapılmalıdır.
- **`Aggregate` Parçalarını Ayrı Transaction'larda Kaydetmek:** `orders` tablosuna kayıt atıp `order_lines` kaydını farklı bir transaction'da yapmak, yarıda kesilen bir işlemde hiçbir kalem içermeyen öksüz siparişler bırakır.

---

## Öğrenciler İçin Düşündürücü Soru

> `JdbcOrderRepository.save(order)` içinde `UPDATE` deneyip etkilenen satır `0` ise `INSERT` yapıyoruz ve ardından `DELETE FROM order_lines WHERE order_id = ?` diyerek tüm satırları silip yeniden ekliyoruz. Bu yaklaşım küçük siparişlerde pratik görünüyor olsa da `Order` nesnesinde sadece 1 alan değiştiğinde bile tüm satırların silinip tekrar yazılmasının ne gibi maliyetleri olabilir? Bunu daha verimli veya otomatik hale getiren araçlar *(ör. JPA Dirty Checking)* hangi bu işi nasıl çözer ve ne gibi bedeller ister?

---

## Kaynaklar

1. **Resmi Dokümantasyon:** Redgate Flyway — *Getting started with Flyway*  
   https://documentation.red-gate.com/fd/quickstart-how-flyway-works-184127223.html
2. **Kitap:** Martin Fowler — *Patterns of Enterprise Application Architecture* (Addison-Wesley, 2002) — *Data Mapper* ve *Unit of Work* bölümleri.
3. **Repo İçi İlgili Notlar:**
   - [Bölüm 12: Persistence Boundary, JDBC ve Flyway](../../java-chapter-12.md)
