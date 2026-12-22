package dev.cubestrider;

import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import dev.cubestrider.Attempt.Score;

/** Keep every finish. */
final class Scores implements AutoCloseable {
    record Entry(String name,Score score) {}
    private final Connection db;
    private static final String ORDER="points DESC, miss, id";
    Scores(Path file) throws SQLException {
        db=DriverManager.getConnection("jdbc:sqlite:"+file.toAbsolutePath());
        try(var s=db.createStatement()) {
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS finishes (
                    id INTEGER PRIMARY KEY, song TEXT, uuid TEXT, name TEXT, points INTEGER,
                    perfect INTEGER, early INTEGER, late INTEGER, miss INTEGER, combo INTEGER,
                    deaths INTEGER, retries INTEGER, finished_at TEXT DEFAULT CURRENT_TIMESTAMP)
                """);
            s.executeUpdate("CREATE INDEX IF NOT EXISTS personal ON finishes(song,uuid,"+ORDER+")");
        }
    }
    void record(String song, UUID player, String name, Score score) throws SQLException {
        try(var s=db.prepareStatement("""
                INSERT INTO finishes(song,uuid,name,points,perfect,early,late,miss,combo,deaths,retries)
                VALUES(?,?,?,?,?,?,?,?,?,?,?)""")) {
            s.setString(1,song);
            s.setString(2,player.toString());
            s.setString(3,name);
            s.setInt(4,score.points());
            s.setInt(5,score.perfect());
            s.setInt(6,score.early());
            s.setInt(7,score.late());
            s.setInt(8,score.miss());
            s.setInt(9,score.maxCombo());
            s.setInt(10,score.deaths());
            s.setInt(11,score.retries());
            s.executeUpdate();
        }
    }
    private Score read(ResultSet r) throws SQLException {
        return new Score(r.getInt("points"),r.getInt("perfect"),r.getInt("early"),r.getInt("late"),
                r.getInt("miss"),r.getInt("combo"),r.getInt("deaths"),r.getInt("retries"));
    }
    Score best(String song,UUID id) throws SQLException {
        try(var s=db.prepareStatement("SELECT * FROM finishes WHERE song=? AND uuid=? ORDER BY "+ORDER+" LIMIT 1")) {
            s.setString(1,song);
            s.setString(2,id.toString());
            try(var r=s.executeQuery()) { return r.next()?read(r):null; }
        }
    }
    List<Entry> top(String song) throws SQLException {
        var list=new ArrayList<Entry>();
        String sql="SELECT * FROM (SELECT *, row_number() OVER (PARTITION BY uuid ORDER BY "+ORDER+
            ") AS place FROM finishes WHERE song=?) WHERE place=1 ORDER BY "+ORDER+" LIMIT 10";
        try(var s=db.prepareStatement(sql)) {
            s.setString(1,song);
            try(var row=s.executeQuery()) {
                while(row.next()) list.add(new Entry(row.getString("name"),read(row)));
            }
        }
        return list;
    }
    public void close() throws SQLException { db.close(); }
}
