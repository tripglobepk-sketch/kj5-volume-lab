package dev.kj5.bridge;

/** The document served at /openapi.json: one operation, `POST /sh`, plus `GET /ping`. */
final class OpenApi {

    private OpenApi() {
    }

    static final String SPEC = """
{
  "openapi": "3.0.3",
  "info": {
    "title": "KJ5 phone bridge",
    "version": "1.0",
    "description": "Runs one shell command on the TECNO Spark 20 (KJ5) over WiFi. Every request except this document needs the token in X-Api-Key (or ?key=)."
  },
  "paths": {
    "/sh": {
      "post": {
        "operationId": "sh",
        "summary": "Run one shell command on the phone",
        "description": "Runs through su when root is enabled in the app, otherwise sh. Output is truncated to the last 20000 characters.",
        "requestBody": {
          "required": true,
          "content": {
            "application/json": {
              "schema": {
                "type": "object",
                "required": ["cmd"],
                "properties": {
                  "cmd": {"type": "string", "description": "Shell command"}
                }
              }
            }
          }
        },
        "responses": {
          "200": {
            "description": "The command ran",
            "content": {
              "application/json": {
                "schema": {
                  "type": "object",
                  "properties": {
                    "code": {"type": "integer", "description": "Exit code, 124 on timeout"},
                    "out": {"type": "string", "description": "Standard output, last 20000 characters"},
                    "err": {"type": "string", "description": "Standard error, last 20000 characters"}
                  }
                }
              }
            }
          },
          "401": {"description": "X-Api-Key missing or wrong"},
          "400": {"description": "cmd missing"}
        }
      }
    },
    "/ping": {
      "get": {
        "operationId": "ping",
        "summary": "Is the bridge up, and do commands run as root",
        "responses": {
          "200": {
            "description": "Always answers when the bridge is up",
            "content": {
              "application/json": {
                "schema": {
                  "type": "object",
                  "properties": {
                    "ok": {"type": "boolean"},
                    "root": {"type": "boolean", "description": "Commands go through su"},
                    "device": {"type": "string"},
                    "port": {"type": "integer"}
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}
""";
}
