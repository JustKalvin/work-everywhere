package dev.workeverywhere;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

/** Loopback-only substitute for the hosted model. No laptop or account token is involved. */
final class ModelFixture implements Closeable {
    private final ServerSocket server=new ServerSocket(0,10,InetAddress.getByName("127.0.0.1"));
    volatile boolean sawHistory;
    ModelFixture() throws IOException {
        new Thread(() -> {
            while(!server.isClosed()) try(Socket client=server.accept()) { answer(client); }
            catch(Exception ignored) { }
        },"on-device-model").start();
    }
    int port() { return server.getLocalPort(); }
    public void close() throws IOException { server.close(); }
    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(int b;(b=in.read())!=-1 && b!='\n';) {
            if(b!='\r') out.write(b);
            if(out.size()>8192) throw new IOException("header too long");
        }
        return out.toString("UTF-8");
    }
    private static String event(String type,JSONObject body) throws JSONException {
        return "event: "+type+"\ndata: "+body.put("type",type)+"\n\n";
    }
    private void answer(Socket client) throws Exception {
        client.setSoTimeout(15000);
        InputStream in=new BufferedInputStream(client.getInputStream());
        String request=line(in);
        int length=0;
        for(String header;!(header=line(in)).isEmpty();) {
            if(header.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:"))
                length=Integer.parseInt(header.substring(header.indexOf(':')+1).trim());
        }
        if(length<0 || length>8*1024*1024) return;
        byte[] bytes=new byte[length];
        new DataInputStream(in).readFully(bytes);
        String body=new String(bytes,StandardCharsets.UTF_8), content="{}", mime="application/json";
        if(request.contains("/count_tokens")) content="{\"input_tokens\":10}";
        else if(request.contains("/messages") || request.contains("/responses")) {
            sawHistory|=body.contains("SAPPHIRE-SEVEN") && body.contains("What was the code word?");
            if(request.contains("/messages")) {
                JSONObject msg=new JSONObject("{\"id\":\"msg_test\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-sonnet-4-6\",\"content\":[],\"stop_reason\":null,\"stop_sequence\":null,\"usage\":{\"input_tokens\":5,\"output_tokens\":1}}");
                JSONObject block=new JSONObject().put("type","text").put("text","SAPPHIRE-SEVEN");
                if(new JSONObject(body).optBoolean("stream")) {
                    mime="text/event-stream";
                    content=event("message_start",new JSONObject().put("message",msg))
                        +event("content_block_start",new JSONObject().put("index",0).put("content_block",new JSONObject().put("type","text").put("text","")))
                        +event("content_block_delta",new JSONObject().put("index",0).put("delta",new JSONObject().put("type","text_delta").put("text","SAPPHIRE-SEVEN")))
                        +event("content_block_stop",new JSONObject().put("index",0))
                        +event("message_delta",new JSONObject().put("delta",new JSONObject().put("stop_reason","end_turn")).put("usage",new JSONObject().put("output_tokens",1)))
                        +event("message_stop",new JSONObject());
                } else content=msg.put("content",new JSONArray().put(block)).put("stop_reason","end_turn").toString();
            } else {
                mime="text/event-stream";
                JSONObject item=new JSONObject("{\"id\":\"msg_fixture\",\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"SAPPHIRE-SEVEN\"}]}");
                JSONObject response=new JSONObject("{\"id\":\"resp_fixture\",\"object\":\"response\",\"status\":\"completed\",\"usage\":{\"input_tokens\":8,\"output_tokens\":2,\"total_tokens\":10}}");
                content=event("response.created",new JSONObject().put("response",new JSONObject().put("id","resp_fixture")))
                    +event("response.output_item.done",new JSONObject().put("output_index",0).put("item",item))
                    +event("response.completed",new JSONObject().put("response",response.put("output",new JSONArray().put(item))));
            }
        }
        byte[] reply=content.getBytes(StandardCharsets.UTF_8);
        OutputStream out=client.getOutputStream();
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: "+mime+"\r\nConnection: close\r\nContent-Length: "+reply.length+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(reply); out.flush();
    }
}
