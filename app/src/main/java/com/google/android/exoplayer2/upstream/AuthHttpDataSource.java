package com.google.android.exoplayer2.upstream;

import fr.moniptv.core.Auth;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Adds the password to requests for its own server only. Lives in ExoPlayer's package because
 * openConnection, called once per redirect, is the one place where the final address is known.
 */
public final class AuthHttpDataSource extends DefaultHttpDataSource {
    private final Auth auth;

    private AuthHttpDataSource(String userAgent, Auth auth, RequestProperties headers) {
        super(userAgent, 12000, 15000, /* allowCrossProtocolRedirects= */ true, headers);
        this.auth = auth;
    }

    @Override HttpURLConnection openConnection(URL url) throws IOException {
        HttpURLConnection c = super.openConnection(url);
        String h = auth == null ? null : auth.headerFor(url);
        if (h != null) c.setRequestProperty("Authorization", h);
        return c;
    }

    public static final class Factory extends BaseFactory {
        private final String userAgent;
        private final Auth auth;

        public Factory(String userAgent, Auth auth) {
            this.userAgent = userAgent;
            this.auth = auth;
        }

        @Override protected HttpDataSource createDataSourceInternal(RequestProperties headers) {
            return new AuthHttpDataSource(userAgent, auth, headers);
        }
    }
}
