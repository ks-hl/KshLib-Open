# KshLib-Open
The database layer of KshLib: a small JDBC helper for SQLite and MySQL/MariaDB
(pooling, transactions, ID tables, cached sets) with the functional interfaces
and caches it uses. Used by AuxProtect (https://github.com/ks-hl/AuxProtect).

## Maven
Repository https://maven.atownyserver.com/, dependency dev.kshl:KshLib-Open:1.0

## Building
mvn package (JDK 17 or newer). Tests use an embedded MariaDB. Set
KSHLIB_TEST_MYSQL=host:port to run them against a real server
(database "test", user "test", password "password").

## License
MIT
