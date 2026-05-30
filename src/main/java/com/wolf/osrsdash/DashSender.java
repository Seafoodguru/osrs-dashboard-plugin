package com.wolf.osrsdash;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/*
 * Buffers DashEvents and flushes them to the backend in batches.
 *
 * Design:
 *  - Events are queued, not sent immediately — StatChanged can fire
 *    rapidly, so we batch and flush on a timer (see the plugin's
 *    scheduled flush).
 *  - On a failed flush, the batch is put BACK on the queue so the
 *    next flush retries it. Cheap insurance against brief network
 *    blips or the Beelink being momentarily down.
 *  - The queue is bounded so a long outage can't grow it forever.
 */
@Slf4j
public class DashSender
{
    private static final MediaType JSON = MediaType.parse("application/json");
    private static final int MAX_QUEUE = 5000;   // drop oldest beyond this
    private static final int MAX_BATCH = 200;    // events per POST

    private final OkHttpClient http;
    private final Gson gson;
    private final ConcurrentLinkedQueue<DashEvent> queue = new ConcurrentLinkedQueue<>();

    private volatile String baseUrl = "";
    private volatile String token = "";

    // Gson is injected from the client — the Plugin Hub forbids creating
    // fresh Gson instances (always reuse the client's shared one).
    public DashSender(OkHttpClient http, Gson gson)
    {
        this.http = http;
        this.gson = gson;
    }

    public void configure(String baseUrl, String token)
    {
        // Trim a trailing slash so we can append "/api/ingest" cleanly.
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.token = token == null ? "" : token.trim();
    }

    /** Queue one event for the next flush. */
    public void enqueue(DashEvent event)
    {
        queue.add(event);
        while (queue.size() > MAX_QUEUE)
        {
            queue.poll(); // shed oldest — recent data matters more
        }
    }

    /** Send up to MAX_BATCH queued events. Safe to call on a timer. */
    public void flush()
    {
        if (baseUrl.isEmpty() || token.isEmpty() || queue.isEmpty())
        {
            return;
        }

        // Drain a batch off the queue.
        List<DashEvent> batch = new ArrayList<>();
        for (int i = 0; i < MAX_BATCH; i++)
        {
            DashEvent e = queue.poll();
            if (e == null)
            {
                break;
            }
            batch.add(e);
        }
        if (batch.isEmpty())
        {
            return;
        }

        String body = gson.toJson(batch);
        Request request = new Request.Builder()
            .url(baseUrl + "/api/ingest")
            .header("X-Ingest-Token", token)
            .post(RequestBody.create(JSON, body))
            .build();

        http.newCall(request).enqueue(new Callback()
        {
            @Override
            public void onFailure(Call call, IOException e)
            {
                // Network failure — requeue the batch for next flush.
                log.debug("osrs-dash flush failed, requeueing {} events", batch.size());
                requeue(batch);
            }

            @Override
            public void onResponse(Call call, Response response)
            {
                try (Response r = response)
                {
                    if (!r.isSuccessful())
                    {
                        // 5xx => transient, retry. 4xx => our bug or a
                        // bad token; don't spin forever, just log it.
                        if (r.code() >= 500)
                        {
                            requeue(batch);
                        }
                        else
                        {
                            log.warn("osrs-dash backend rejected batch: HTTP {}", r.code());
                        }
                    }
                }
            }
        });
    }

    private void requeue(List<DashEvent> batch)
    {
        // Re-add at the tail; ordering is best-effort, not strict.
        for (DashEvent e : batch)
        {
            queue.add(e);
        }
        while (queue.size() > MAX_QUEUE)
        {
            queue.poll();
        }
    }

    public int pending()
    {
        return queue.size();
    }
}
