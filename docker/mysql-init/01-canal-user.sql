-- Canal 订阅 binlog 所需权限（密码与 docker/canal/conf/mealhub/instance.properties 中 canal.instance.dbPassword 一致）
CREATE USER IF NOT EXISTS 'canal'@'%' IDENTIFIED BY 'canal';
GRANT SELECT, REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO 'canal'@'%';
FLUSH PRIVILEGES;
