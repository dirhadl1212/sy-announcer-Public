package kr.sy.announcer

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * 매장 와이파이에서 PC가 보내는 방송 요청을 받는 작은 서버.
 *  GET  /ping?code=1234
 *  POST /announce  {"kind":"done|check","plate":"83머4472","code":"1234"}
 *  POST /stop      {"code":"1234"}
 */
class HttpServer(private val ctx: Context, private val port: Int) {
    private val curOrigin = ThreadLocal<String>()
    private var server: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(10)
    @Volatile private var running = false

    fun start() {
        if (running) return
        running = true
        Thread({
            while (running) {
                try {
                    val ss = ServerSocket()
                    ss.reuseAddress = true
                    ss.bind(InetSocketAddress(port))
                    server = ss
                    while (running) {
                        val s = ss.accept()
                        pool.execute { handle(s) }
                    }
                } catch (_: Exception) {
                    if (running) Thread.sleep(2000) // 포트가 잠시 막혔으면 다시 시도
                }
            }
        }, "http-server").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try { server?.close() } catch (_: Exception) {}
    }

    private fun handle(s: Socket) {
        s.use { sock ->
            try {
                sock.soTimeout = 5000
                val input = sock.getInputStream()
                val head = readHead(input) ?: return
                val lines = head.split("\r\n")
                val parts = lines[0].split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val target = parts[1]
                var len = 0
                var origin = ""
                var host = ""
                for (l in lines.drop(1)) {
                    val i = l.indexOf(':')
                    if (i <= 0) continue
                    val k = l.substring(0, i).trim()
                    val v = l.substring(i + 1).trim()
                    when {
                        k.equals("content-length", true) -> len = v.toIntOrNull() ?: 0
                        k.equals("origin", true) -> origin = v
                        k.equals("host", true) -> host = v
                    }
                }
                curOrigin.set(origin)
                val ip = sock.inetAddress.hostAddress ?: ""
                // 보안 1: 웹사이트(나쁜 사이트 포함)에서 오는 요청은 전부 거절 — 우리 PC 확장 프로그램과 앱만 허용
                if (origin.isNotEmpty() && origin != "null" && !origin.startsWith("chrome-extension://"))
                    return respond(sock, 403, JSONObject().put("ok", false).put("error", "origin"))
                // 보안 2: 주소 대신 인터넷 도메인 이름으로 들어온 요청 거절 (웹사이트가 이름을 바꿔치기하는 공격 차단)
                if (!Guard.hostOk(host)) return respond(sock, 403, JSONObject().put("ok", false).put("error", "host"))
                // 보안 3: 연결 코드를 여러 번 틀린 기기는 1시간 차단
                if (Guard.blocked(ip)) return respond(sock, 403, JSONObject().put("ok", false).put("error", "blocked"))
                val body = if (len in 1..4_000_000) readN(input, len) else ""
                val path = target.substringBefore('?')
                val query = parseQuery(target.substringAfter('?', ""))
                val json = try { if (body.isNotBlank()) JSONObject(body) else JSONObject() } catch (_: Exception) { JSONObject() }
                fun param(k: String) = json.optString(k, "").ifEmpty { query[k] ?: "" }

                if (method == "OPTIONS") return respond(sock, 204, null)

                val prefs = Prefs(ctx)
                val codeOk = param("code") == prefs.code
                // 4자리를 다 넣었는데 틀림 (빈 코드·입력 중인 코드는 세지 않음)
                if (!codeOk && param("code").length >= 4) {
                    if (Guard.fail(ctx, ip)) return respond(sock, 403, JSONObject().put("ok", false).put("error", "blocked"))
                } else if (codeOk) Guard.ok(ip)

                when (path) {
                    "/ping" -> respond(sock, 200, JSONObject()
                        .put("ok", true)
                        .put("app", "sy-announcer")
                        .put("version", BuildConfig.VERSION_NAME)
                        .put("codeOk", codeOk))
                    "/announce" -> {
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        val kind = if (param("kind") == "check") "check" else "done"
                        val plate = Plates.normalize(param("plate"))
                        if (!Plates.isPlate(plate)) return respond(sock, 400, JSONObject().put("ok", false).put("error", "plate"))
                        Announcer.get(ctx).enqueue(kind, plate, "PC")
                        respond(sock, 200, JSONObject().put("ok", true))
                    }
                    "/inbox" -> {
                        // 휴대폰이 '나한테 온 전화·문자 요청 있어?' 하고 물어봄 (최대 25초 대기)
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        prefs.phoneHost = sock.inetAddress.hostAddress ?: ""
                        prefs.phoneSeen = System.currentTimeMillis()
                        respond(sock, 200, JSONObject().put("ok", true).put("jobs", Contact.takeInbox()))
                    }
                    "/status" -> {
                        // 휴대폰이 사진 문자 진행 상황을 알려 줌 → 태블릿·PC 창에 표시
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        Contact.showStatusEverywhere(param("msg").take(300))
                        respond(sock, 200, JSONObject().put("ok", true))
                    }
                    "/saved" -> {
                        // 휴대폰이 연락처 저장 결과를 알려 줌
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        val plate = Plates.normalize(param("plate"))
                        if (!Plates.isPlate(plate)) return respond(sock, 400, JSONObject().put("ok", false))
                        Contact.onSaved(ctx, plate, param("phone").filter(Char::isDigit), param("kind"), param("name").take(60))
                        respond(sock, 200, JSONObject().put("ok", true))
                    }
                    "/found" -> {
                        // 휴대폰이 연락처에서 찾은 번호를 알려 줌
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        val plate = Plates.normalize(param("plate"))
                        if (!Plates.isPlate(plate)) return respond(sock, 400, JSONObject().put("ok", false))
                        Contact.onFound(ctx, plate, param("phone").filter(Char::isDigit), json.optBoolean("strong", false), param("name").take(60))
                        respond(sock, 200, JSONObject().put("ok", true))
                    }
                    "/lookup" -> {
                        // PC: 화면에 번호가 없는 차량 → 휴대폰 연락처에서 찾기
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        val plate = Plates.normalize(param("plate"))
                        if (!Plates.isPlate(plate)) return respond(sock, 400, JSONObject().put("ok", false))
                        // 카호스 고객 이름(예: 김지은)은 info 끝에 붙여 도우미에게 전달 → 차번호로 못 찾으면 이름으로 찾음
                        val customer = param("customer").trim().take(40)
                        val info = param("info").take(3000) + (if (customer.isNotEmpty()) "\n#고객:$customer" else "")
                        val r = Contact.lookupBlocking(ctx, plate, info)
                        respond(sock, 200, JSONObject().put("ok", true).put("phone", r?.phone ?: "")
                            .put("strong", r?.strong == true).put("name", r?.name ?: "").put("answered", r != null))
                    }
                    "/save" -> {
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        val phone = param("phone").filter(Char::isDigit)
                        val plate = Plates.normalize(param("plate"))
                        if (!Plates.isPlate(plate) || !phone.startsWith("01") || !Phones.isPhone(phone))
                            return respond(sock, 400, JSONObject().put("ok", false))
                        val msg = Contact.saveBlocking(ctx, plate, phone, param("info").take(3000))
                        respond(sock, 200, JSONObject().put("ok", true).put("msg", msg ?: ""))
                    }
                    "/call", "/sms", "/photo" -> {
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        val phone = param("phone").filter(Char::isDigit)
                        val plate = Plates.normalize(param("plate")).takeIf { Plates.isPlate(it) }
                        // 번호가 없으면 차번호로 휴대폰 연락처에서 찾음
                        if (phone.isNotEmpty() && !Phones.isPhone(phone)) return respond(sock, 400, JSONObject().put("ok", false).put("error", "phone"))
                        if (plate == null && (path != "/call" || phone.isEmpty())) return respond(sock, 400, JSONObject().put("ok", false).put("error", "plate"))
                        // 사진 문자는 PC가 보낸 사진 목록을 함께 넘김
                        val info = if (path == "/photo") param("photos").take(30000) else param("info").take(3000)
                        val st = Contact.handle(ctx, path.removePrefix("/"), plate, phone, info)
                        respond(sock, st, JSONObject().put("ok", st == 200))
                    }
                    "/missed" -> {
                        // 못 받은 손님 +1 (PC·태블릿에서 누름) → 휴대폰 도우미에 저장
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        val st = Contact.handle(ctx, "missed", null, "", "")
                        respond(sock, st, JSONObject().put("ok", st == 200))
                    }
                    "/pcinbox" -> {
                        // PC 확장이 '할 일 있어?' 하고 물어봄 (카호스 목록 새로 받기)
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        respond(sock, 200, JSONObject().put("ok", true).put("jobs", Contact.takePcInbox()))
                    }
                    "/photos" -> {
                        // PC 크롬 카호스 화면에서 읽은 차량별 정비 사진 목록 보관
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        json.optJSONArray("orders")?.let { PhotoCache.put(it) }
                        respond(sock, 200, JSONObject().put("ok", true))
                    }
                    "/shot" -> {
                        // 휴대폰이 태블릿에서 찍은 정비 사진을 받아 감 (그 차 보관 사진만)
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        val plate = Plates.normalize(param("plate"))
                        val f = (if (Plates.isPlate(plate)) LocalPhotos.find(ctx, plate, param("name")) else null)
                            ?: return respond(sock, 404, JSONObject().put("ok", false))
                        respondFile(sock, f)
                    }
                    "/shotsdone" -> {
                        // 휴대폰이 받아 간 사진은 태블릿에서 지움
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        val plate = Plates.normalize(param("plate"))
                        val arr = json.optJSONArray("names")
                        if (Plates.isPlate(plate) && arr != null)
                            LocalPhotos.remove(ctx, plate, (0 until arr.length()).map { arr.optString(it) }.toSet())
                        respond(sock, 200, JSONObject().put("ok", true))
                    }
                    "/stop" -> {
                        if (!codeOk) return respond(sock, 403, JSONObject().put("ok", false).put("error", "code"))
                        Announcer.get(ctx).stop()
                        respond(sock, 200, JSONObject().put("ok", true))
                    }
                    else -> respond(sock, 404, JSONObject().put("ok", false))
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun readHead(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var last4 = 0
        while (out.size() < 16384) {
            val b = input.read()
            if (b < 0) return null
            out.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) return String(out.toByteArray(), Charsets.UTF_8).trimEnd()
        }
        return null
    }

    private fun readN(input: InputStream, n: Int): String {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(buf, off, n - off)
            if (r < 0) break
            off += r
        }
        return String(buf, 0, off, Charsets.UTF_8)
    }

    private fun parseQuery(q: String): Map<String, String> =
        q.split('&').filter { it.contains('=') }.associate {
            val k = it.substringBefore('=')
            val v = it.substringAfter('=')
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }

    private fun respondFile(sock: Socket, f: java.io.File) {
        val head = "HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: ${f.length()}\r\nConnection: close\r\n\r\n"
        val out = sock.getOutputStream()
        out.write(head.toByteArray(Charsets.UTF_8))
        f.inputStream().use { it.copyTo(out) }
        out.flush()
    }

    private fun respond(sock: Socket, code: Int, json: JSONObject?) {
        val body = (json?.toString() ?: "").toByteArray(Charsets.UTF_8)
        val reason = when (code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 403 -> "Forbidden"; 409 -> "Conflict"; else -> "Not Found" }
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${body.size}\r\n")
            val o = curOrigin.get().orEmpty()
            if (o.startsWith("chrome-extension://")) append("Access-Control-Allow-Origin: $o\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type\r\n")
            append("Access-Control-Allow-Private-Network: true\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = sock.getOutputStream()
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(body)
        out.flush()
    }
}
