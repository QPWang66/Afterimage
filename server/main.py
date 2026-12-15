"""Optional single-worker sports service for licensed providers."""

from fastapi import FastAPI

from .sports import router

app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
app.include_router(router)


@app.get("/health")
async def health():
    return {"ok": True}
