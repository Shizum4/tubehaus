package app.tubehaus.engine

class HttpError(val code: Int, msg: String) : okio.IOException(msg)
