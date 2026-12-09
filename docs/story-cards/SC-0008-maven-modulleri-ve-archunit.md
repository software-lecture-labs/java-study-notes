---
id: SC-0008
title: Maven Modülleri ve ArchUnit ile Mimariyi Koruma
category: Software Architecture & Quality
tags:
  - maven-modules
  - package-by-feature
  - shared-kernel
  - archunit
  - fitness-function
  - adr
related_chapters:
  - java-chapter-09.md
---

# Maven Modülleri ve ArchUnit ile Mimariyi Koruma

- **Category:** Software Architecture & Quality
- **Tags:** `maven-modules` `package-by-feature` `shared-kernel` `archunit` `fitness-function` `adr`

---

## Hikaye

[Yazılım mimarilerindeki bağımlılık yönünü incelediğimiz hikayede](SC-0005-yazilim-mimarilerinde-trade-off-ve-bagimlilik-yonu.md) `domain` katmanının `api` veya `persistence` katmanını görmemesi gerektiğine karar vermiştik. Peki bu kural kağıt üzerinde *(veya bir ADR belgesinde)* kaldığında ne olur?

Yoğun bir hafta tamamlanmak üzere. Fakat sizde bir telaş var. Yetiştirmeniz gereken acil bir iş nedeniyle `domain` içindeki bir sınıfa `persistence` veya `jakarta.*` paketinden bir `import` bilgisi eklemiş bulundunuz. Kod derlendi, birim testler yeşil bayrak kaldırdı. Ancak mimari kural sessizce delinmiş oldu.

Aynı sorun proje büyüyüp **Maven modüllerine** bölünürken de ortaya çıkar. İlk akla gelen yöntem `sales-domain`, `sales-application`, `sales-api` gibi katman bazlı *(package-by-layer)* modüller açmaktır. Ancak bu yapıda *"siparişe indirim ekle"* gibi tek bir iş değişikliği 3-4 modülü birden değiştirmeyi gerektirir. Bunun yerine **package-by-feature** yaklaşımıyla `sales` gibi iş yeteneği modülleri oluşturur, katmanları (`domain`, `api`, `application`, `persistence`) modül içinde paket olarak tutar, tüm iş modüllerinin ortak kullandığı genel tipleri (`Money`, `Address`, `DomainException`, `Specification`) ise `shared-kernel` modülüne alabiliriz.

Fakat burada dikkat edilmesi gereken küçük bir boşluk da vardır. Maven sadece **modül *(JAR)*** sınırını denetler (`shared-kernel` -> `sales` yönünü engelleyebilir). Dolayısıyla aynı modül içindeki iki paket arasındaki `import`'u derleyici engellemez. İşte bu noktada **ArchUnit** devreye girer. ArchUnit, derlenmiş Java bytecode'unu analiz ederek mimari kuralları otomatik birer JUnit testine *(Architectural Fitness Function)* dönüştürür. Mimari kural ihlal edildiğinde `mvn test` doğrudan kırılır.

### Repoda Nerede?

* `week09-maven-modules-and-archunit` çok modüllü *(multi-module)* bir Maven yapısına geçer:
  * `shared-kernel`: Hiçbir iş modülüne bağımlı olmayan genel tipler (`Money`, `Address`, `Specification`, `DomainException`).
  * `sales`: `api`, `application`, `domain` ve `persistence` paketlerini barındıran iş modülü (`shared-kernel`'a bağımlıdır).
  * `app`: Çalıştırılabilir ana uygulama ve eski öğrenme örnekleri.
  * `quality/architecture-tests`: `ArchitectureTest.java` içinde ArchUnit kurallarını barındırır:
    * `domain_does_not_see_other_layers`, `api_is_a_pure_contract`, `persistence_only_sees_domain` *(ADR-0003 bağımlılık matrisi)*.
    * `domain_is_framework_free` (`jakarta..`, `javax..`, `java.sql..` yasağı).
    * `domain_has_no_setters`, `optional_is_not_a_field_type`, `domain_exceptions_share_one_base`.
    * `no_dumping_ground_packages` (`..util..`, `..common..`, `..helper..`, `..misc..` paket yasağı).

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Yaşayan Mimari Dokümantasyonu:** Mimari kurallar yalnızca wiki veya `ADR` dosyalarında yazılı birer temenni olmaktan çıkar ve her `mvn test` çalıştırmasında doğrulanan canlı testlere dönüşür.
- **İş Odaklı Modül Sınırları *(Package-by-Feature)*:** Tek bir iş değişikliği genellikle tek bir iş modülü (`sales`) içinde kalır ve Pull Request'ler küçülür, ekip bağımsızlığı artar.
- **Otomatik Kod Hijyeni:** `setter` yasağı, `Optional` alan yasağı veya `util`/`common` çöplük paketlerinin oluşması *(code review)* mesaisine bırakılmadan engellenir.
- **Döngüsel Bağımlılık Koruması:** Hem Maven reactor (`shared-kernel` <-> `sales` döngüsü) hem de ArchUnit paket düzeyindeki döngüleri erkenden yakalar.

### Eksileri *(Cons)*
- **Test Zamanı Geri Bildirimi:** ArchUnit kuralları derleme zamanında değil test aşamasında çalışır. Bu nedenle IDE `import` yazarken anında kırmızı çizgi göstermez.
- **Derleme ve Test Süresi Maliyeti:** Tüm sınıfların bytecode'unu taramak büyük projelerde test süresine birkaç saniye ekleyebilir.
- **Aşırı Katı Kurallar:** Çok agresif yazılan ArchUnit kuralları, geliştiricileri meşru bir tasarım ihtiyacı için kuralı delmeye veya garip geçici çözümler *(workaround)* üretmeye itebilir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Katmanlara Göre Modül Bölmek *(Package-by-Layer Modules)*:** `project-domain`, `project-service`, `project-repository` şeklinde birçok modül açmak. İş modülü sayısı arttıkça toplam modül sayısı katlanarak büyür *(6 iş alanı x 4 katman = 24 modül)* ve basit bir özellik birden fazla modülde eşzamanlı değişiklik gerektirebilir.
- **Şişen `shared-kernel` *(Shared Kernel Bloat)*:** *"Belki ileride başka modül de kullanır"* düşüncesiyle `OrderId` veya `OrderSpecifications` gibi `sales` alanına özgü tipleri `shared-kernel` içine atmak. Zamanla tüm modüller `shared-kernel` üzerinden birbirlerine görünmez bir şekilde bağlanır.
- **`util` / `common` / `helper` Paketleri Oluşturmak:** Sorumluluğu belirsiz sınıfları bu paketlere doldurmak yüksek coupling'e yol açan bir çöplük paket *(dumping ground)* anti-pattern'idir.
- **Mimariyi Sadece Code Review'a Bırakmak:** Acil bir teslimat sırasında ilk ihlal gözden kaçar ve bir kez delinen kural kısa sürede kopyalanarak yayılır.

---

## Öğrenciler İçin Düşündürücü Soru

> `week09` yapısında `OrderId` ve `CustomerId` tipleri `shared-kernel` yerine `sales.domain` altında tutuluyor. Yarın sisteme `shipping` veya `billing` adında ikinci bir iş modülü eklendiğinde ve bu modüllerin de `OrderId` bilgisini referanslaması gerektiğinde, `OrderId`'yi `shared-kernel`'a mı taşırsınız yoksa modüller arası bir sözleşme (`sales.api` veya event) üzerinden mi ilerlersiniz? Neden?

---

## Kaynaklar

1. **Resmi Dokümantasyon:** ArchUnit User Guide  
   https://www.archunit.org/userguide/html/000_Index.html
2. **Kitap:** Neal Ford, Rebecca Parsons, Patrick Kua — *Building Evolutionary Architectures* (O'Reilly, 2017 / 2nd Ed. 2022) — *Architectural Fitness Functions* bölümü.
3. **Repo İçi İlgili Notlar:**
   - [Bölüm 09: Maven Modülleri ve ArchUnit Kullanımı](../../java-chapter-09.md)
   - [ADR-0003: Modül ve Paket Bağımlılıklarının Yönü](../adr/ADR-0003.md)
