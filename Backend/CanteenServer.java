import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.sql.*;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


public class CanteenServer {
    private static final Set<String> ADMIN_SESSIONS = ConcurrentHashMap.newKeySet();
    private static final SecureRandom RANDOM = new SecureRandom();
    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);

        server.createContext("/api/admin/login", exchange -> {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            String user = System.getenv("CANTEEN_ADMIN_USER");
            String password = System.getenv("CANTEEN_ADMIN_PASSWORD");
            String body = readBody(exchange);
            if (user == null || password == null || password.isBlank()) {
                sendJson(exchange, 503, "{\"error\":\"Admin login is not configured on the server\"}");
                return;
            }
            if (!user.equals(extractString(body, "username", "")) ||
                    !password.equals(extractString(body, "password", ""))) {
                sendJson(exchange, 401, "{\"error\":\"Invalid admin username or password\"}");
                return;
            }
            byte[] tokenBytes = new byte[32];
            RANDOM.nextBytes(tokenBytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
            ADMIN_SESSIONS.add(token);
            exchange.getResponseHeaders().add("Set-Cookie", "admin_session=" + token + "; HttpOnly; SameSite=Strict; Path=/");
            sendJson(exchange, 200, "{\"ok\":true}");
        });

        server.createContext("/api/admin/logout", exchange -> {
            String token = adminToken(exchange);
            if (token != null) ADMIN_SESSIONS.remove(token);
            exchange.getResponseHeaders().add("Set-Cookie", "admin_session=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0");
            sendJson(exchange, 200, "{\"ok\":true}");
        });

        server.createContext("/api/admin/status", exchange -> {
            sendJson(exchange, 200, "{\"authenticated\":" + isAdmin(exchange) + "}");
        });

        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/")) path = "/index.html";
            File file = new File("Front end" + path);
            if (file.exists() && !file.isDirectory()) {
                String contentType = "text/html; charset=UTF-8";
                if (path.endsWith(".css")) contentType = "text/css; charset=UTF-8";
                else if (path.endsWith(".js")) contentType = "application/javascript; charset=UTF-8";
                exchange.getResponseHeaders().set("Content-Type", contentType);
                byte[] bytes = Files.readAllBytes(Paths.get(file.getPath()));
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            } else {
                sendJson(exchange, 404, "{\"error\":\"File Not Found\"}");
            }
        });

        server.createContext("/api/auth", exchange -> {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            String body = readBody(exchange);
            String mode = extractString(body, "mode", "login");
            String name = extractString(body, "name", "");
            String rollNo = extractString(body, "rollNo", "");
            String password = extractString(body, "password", "");

            if (rollNo.isEmpty() || password.isEmpty()) {
                sendJson(exchange, 400, "{\"error\":\"Roll number and password are required\"}");
                return;
            }

            try (Connection conn = DBConnection.getConnection()) {
                if ("register".equalsIgnoreCase(mode)) {
                    if (name.isEmpty()) {
                        sendJson(exchange, 400, "{\"error\":\"Full name is required for registration\"}");
                        return;
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO students (full_name, roll_no, password_hash) VALUES (?, ?, ?)")) {
                        ps.setString(1, name);
                        ps.setString(2, rollNo);
                        ps.setString(3, password);
                        ps.executeUpdate();
                    }
                    sendJson(exchange, 200, String.format(
                            "{\"name\":\"%s\",\"rollNo\":\"%s\"}", escapeJson(name), escapeJson(rollNo)));
                } else {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT full_name, roll_no FROM students WHERE roll_no = ? AND password_hash = ?")) {
                        ps.setString(1, rollNo);
                        ps.setString(2, password);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                sendJson(exchange, 200, String.format(
                                        "{\"name\":\"%s\",\"rollNo\":\"%s\"}",
                                        escapeJson(rs.getString("full_name")),
                                        escapeJson(rs.getString("roll_no"))));
                            } else {
                                sendJson(exchange, 401, "{\"error\":\"Invalid roll number or password\"}");
                            }
                        }
                    }
                }
            } catch (SQLIntegrityConstraintViolationException e) {
                sendJson(exchange, 409, "{\"error\":\"Roll number already registered\"}");
            } catch (Exception e) {
                e.printStackTrace();
                sendJson(exchange, 500, "{\"error\":\"Database error\"}");
            }
        });

        server.createContext("/api/menu", exchange -> {
            String method = exchange.getRequestMethod();
            boolean includeUnavailable = "true".equalsIgnoreCase(exchange.getRequestURI().getRawQuery());
            if ((!"GET".equalsIgnoreCase(method) || includeUnavailable) && !isAdmin(exchange)) {
                sendJson(exchange, 401, "{\"error\":\"Admin login required\"}");
                return;
            }
            try (Connection conn = DBConnection.getConnection()) {
                if ("GET".equalsIgnoreCase(method)) {
                    String sql = includeUnavailable
                            ? "SELECT * FROM menu_items ORDER BY item_id ASC"
                            : "SELECT * FROM menu_items WHERE available = TRUE ORDER BY item_id ASC";
                    StringBuilder json = new StringBuilder("[");
                    try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                        boolean first = true;
                        while (rs.next()) {
                            if (!first) json.append(",");
                            json.append(String.format(
                                    "{\"id\":%d,\"name\":\"%s\",\"category\":\"%s\",\"price\":%.2f,\"prepTime\":%d,\"emoji\":\"%s\",\"available\":%s}",
                                    rs.getInt("item_id"),
                                    escapeJson(rs.getString("name")),
                                    escapeJson(rs.getString("category")),
                                    rs.getDouble("price"),
                                    rs.getInt("prep_time"),
                                    escapeJson(rs.getString("emoji")),
                                    rs.getBoolean("available")));
                            first = false;
                        }
                    }
                    json.append("]");
                    sendJson(exchange, 200, json.toString());
                } else if ("POST".equalsIgnoreCase(method)) {
                    String body = readBody(exchange);
                    String name = extractString(body, "name", "");
                    String category = extractString(body, "category", "Snacks");
                    double price = extractDouble(body, "price", 30.0);
                    int prepTime = extractInt(body, "prepTime", 5);
                    String emoji = extractString(body, "emoji", "🍽️");
                    boolean available = extractBoolean(body, "available", true);

                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO menu_items (name, category, price, prep_time, emoji, available) VALUES (?, ?, ?, ?, ?, ?)",
                            Statement.RETURN_GENERATED_KEYS)) {
                        ps.setString(1, name);
                        ps.setString(2, category);
                        ps.setDouble(3, price);
                        ps.setInt(4, prepTime);
                        ps.setString(5, emoji);
                        ps.setBoolean(6, available);
                        ps.executeUpdate();
                        int id = 0;
                        try (ResultSet keys = ps.getGeneratedKeys()) {
                            if (keys.next()) id = keys.getInt(1);
                        }
                        sendJson(exchange, 201, "{\"id\":" + id + "}");
                    }
                } else if ("PUT".equalsIgnoreCase(method)) {
                    String body = readBody(exchange);
                    int id = extractInt(body, "id", 0);
                    String name = extractString(body, "name", "");
                    String category = extractString(body, "category", "Snacks");
                    double price = extractDouble(body, "price", 30.0);
                    int prepTime = extractInt(body, "prepTime", 5);
                    String emoji = extractString(body, "emoji", "🍽️");
                    boolean available = extractBoolean(body, "available", true);

                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE menu_items SET name=?, category=?, price=?, prep_time=?, emoji=?, available=? WHERE item_id=?")) {
                        ps.setString(1, name);
                        ps.setString(2, category);
                        ps.setDouble(3, price);
                        ps.setInt(4, prepTime);
                        ps.setString(5, emoji);
                        ps.setBoolean(6, available);
                        ps.setInt(7, id);
                        ps.executeUpdate();
                    }
                    sendJson(exchange, 200, "{\"updated\":true}");
                } else if ("DELETE".equalsIgnoreCase(method)) {
                    String query = exchange.getRequestURI().getRawQuery();
                    int id = 0;
                    if (query != null && query.startsWith("id=")) {
                        id = Integer.parseInt(query.substring(3).split("&")[0]);
                    }
                    try (PreparedStatement ps = conn.prepareStatement("DELETE FROM menu_items WHERE item_id=?")) {
                        ps.setInt(1, id);
                        ps.executeUpdate();
                    }
                    sendJson(exchange, 200, "{\"deleted\":true}");
                } else {
                    sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                }
            } catch (Exception e) {
                e.printStackTrace();
                sendJson(exchange, 500, "{\"error\":\"Menu operation failed\"}");
            }
        });

        server.createContext("/api/orders", exchange -> {
            String method = exchange.getRequestMethod();
            if (("PATCH".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)) && !isAdmin(exchange)) {
                sendJson(exchange, 401, "{\"error\":\"Admin login required\"}");
                return;
            }
            try (Connection conn = DBConnection.getConnection()) {
                if ("GET".equalsIgnoreCase(method)) {
                    String query = exchange.getRequestURI().getRawQuery();
                    String rollFilter = null;
                    if (query != null && query.startsWith("rollNo=")) {
                        rollFilter = java.net.URLDecoder.decode(query.substring(7).split("&")[0], StandardCharsets.UTF_8);
                    }
                    if ((rollFilter == null || rollFilter.isEmpty()) && !isAdmin(exchange)) {
                        sendJson(exchange, 401, "{\"error\":\"Admin login required to view all orders\"}");
                        return;
                    }
                    String sql = (rollFilter != null && !rollFilter.isEmpty())
                            ? "SELECT * FROM orders WHERE roll_no = ? ORDER BY order_seq DESC"
                            : "SELECT * FROM orders ORDER BY order_seq ASC";
                    StringBuilder json = new StringBuilder("[");
                    try (PreparedStatement ps = conn.prepareStatement(sql)) {
                        if (rollFilter != null && !rollFilter.isEmpty()) {
                            ps.setString(1, rollFilter);
                        }
                        try (ResultSet rs = ps.executeQuery()) {
                            boolean first = true;
                            while (rs.next()) {
                                if (!first) json.append(",");
                                json.append(String.format(
                                        "{\"seq\":%d,\"token\":\"%s\",\"rollNo\":\"%s\",\"studentName\":\"%s\",\"items\":\"%s\",\"total\":%.2f,\"status\":\"%s\"}",
                                        rs.getInt("order_seq"),
                                        escapeJson(rs.getString("token_code")),
                                        escapeJson(rs.getString("roll_no")),
                                        escapeJson(rs.getString("student_name")),
                                        escapeJson(rs.getString("items_summary")),
                                        rs.getDouble("total_amount"),
                                        escapeJson(rs.getString("status"))));
                                first = false;
                            }
                        }
                    }
                    json.append("]");
                    sendJson(exchange, 200, json.toString());
                } else if ("POST".equalsIgnoreCase(method)) {
                    String body = readBody(exchange);
                    String rollNo = extractString(body, "rollNo", "GUEST");
                    String studentName = extractString(body, "studentName", "Student");
                    String itemsSummary = extractString(body, "itemsSummary", "");
                    double total = extractDouble(body, "total", 0.0);

                    int nextSeq = 101;
                    try (Statement st = conn.createStatement();
                         ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(order_seq), 100) + 1 AS next_seq FROM orders")) {
                        if (rs.next()) nextSeq = rs.getInt("next_seq");
                    }
                    String tokenCode = "C" + nextSeq;

                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO orders (token_code, roll_no, student_name, items_summary, total_amount, status) VALUES (?, ?, ?, ?, ?, 'PENDING')")) {
                        ps.setString(1, tokenCode);
                        ps.setString(2, rollNo);
                        ps.setString(3, studentName);
                        ps.setString(4, itemsSummary);
                        ps.setDouble(5, total);
                        ps.executeUpdate();
                    }
                    sendJson(exchange, 201, String.format(
                            "{\"token\":\"%s\",\"status\":\"PENDING\"}", escapeJson(tokenCode)));
                } else if ("PATCH".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)) {
                    String body = readBody(exchange);
                    String token = extractString(body, "token", "");
                    String status = extractString(body, "status", "PREPARING").toUpperCase();
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE orders SET status = ? WHERE token_code = ?")) {
                        ps.setString(1, status);
                        ps.setString(2, token);
                        ps.executeUpdate();
                    }
                    sendJson(exchange, 200, "{\"updated\":true}");
                } else {
                    sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                }
            } catch (Exception e) {
                e.printStackTrace();
                sendJson(exchange, 500, "{\"error\":\"Order operation failed\"}");
            }
        });

        server.createContext("/api/stats", exchange -> {
            if (!isAdmin(exchange)) {
                sendJson(exchange, 401, "{\"error\":\"Admin login required\"}");
                return;
            }
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            try (Connection conn = DBConnection.getConnection();
                 Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT COUNT(*) AS total_orders, COALESCE(SUM(total_amount), 0) AS total_sales FROM orders")) {
                int count = 0;
                double sales = 0.0;
                if (rs.next()) {
                    count = rs.getInt("total_orders");
                    sales = rs.getDouble("total_sales");
                }
                sendJson(exchange, 200, String.format(
                        "{\"dailyOrders\":%d,\"totalSales\":%.2f}", count, sales));
            } catch (Exception e) {
                e.printStackTrace();
                sendJson(exchange, 500, "{\"error\":\"Stats error\"}");
            }
        });

        server.setExecutor(null);
        server.start();
        System.out.println("Server started! Open http://localhost:8080 in your browser.");
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String adminToken(HttpExchange exchange) {
        List<String> cookies = exchange.getRequestHeaders().get("Cookie");
        if (cookies == null) return null;
        for (String cookieHeader : cookies) {
            for (String cookie : cookieHeader.split(";")) {
                String[] pair = cookie.trim().split("=", 2);
                if (pair.length == 2 && "admin_session".equals(pair[0])) return pair[1];
            }
        }
        return null;
    }

    private static boolean isAdmin(HttpExchange exchange) {
        String token = adminToken(exchange);
        return token != null && ADMIN_SESSIONS.contains(token);
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String escapeJson(String val) {
        if (val == null) return "";
        return val.replace("\\", "\\\\")
                  .replace("\"", "\\\"")
                  .replace("\n", "\\n")
                  .replace("\r", "");
    }

    private static String extractString(String json, String key, String fallback) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").matcher(json);
        if (m.find()) {
            return m.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
        }
        return fallback;
    }

    private static double extractDouble(String json, String key, double fallback) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").matcher(json);
        return m.find() ? Double.parseDouble(m.group(1)) : fallback;
    }

    private static int extractInt(String json, String key, int fallback) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        return m.find() ? Integer.parseInt(m.group(1)) : fallback;
    }

    private static boolean extractBoolean(String json, String key, boolean fallback) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(true|false)").matcher(json);
        return m.find() ? Boolean.parseBoolean(m.group(1)) : fallback;
    }
}