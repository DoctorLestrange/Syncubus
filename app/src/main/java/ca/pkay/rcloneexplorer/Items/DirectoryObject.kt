package ca.pkay.rcloneexplorer.Items

class DirectoryObject {
    private var currentDir: String = ""
    private var directoryContent: MutableList<FileItem> = ArrayList()
    private val directoryCache: MutableMap<String, List<FileItem>> = HashMap()
    private val directoryValidity: MutableMap<String, Long> = HashMap()

    fun set(path: String, content: List<FileItem>) {
        currentDir = path
        directoryContent = ArrayList(content)
        directoryCache[path] = ArrayList(directoryContent)
        directoryValidity[path] = System.currentTimeMillis()
    }

    fun setPath(path: String) {
        currentDir = path
        directoryContent.clear()
    }

    fun setContent(content: List<FileItem>) {
        directoryContent = ArrayList(content)
        directoryCache[currentDir] = ArrayList(content)
        directoryValidity[currentDir] = System.currentTimeMillis()
    }

    fun restoreFromCache(path: String) {
        currentDir = path
        directoryContent = ArrayList(directoryCache[path].orEmpty())
    }

    fun clear() {
        currentDir = ""
        directoryContent.clear()
        directoryCache.clear()
        directoryValidity.clear()
    }

    val isDirectoryContentEmpty: Boolean
        get() = directoryContent.isEmpty()

    val currentPath: String
        get() = currentDir

    @Synchronized
    fun getDirectoryContent(): List<FileItem> = ArrayList(directoryContent)

    val isContentValid: Boolean
        get() = isContentValid(currentDir)

    fun isContentValid(path: String): Boolean {
        val dirTime = directoryValidity[path] ?: return true
        return (System.currentTimeMillis() - dirTime) < DIR_VALID_TIME
    }

    fun isPathInCache(path: String): Boolean = directoryCache.containsKey(path)

    fun removePathFromCache(path: String) {
        directoryCache.remove(path)
        directoryValidity.remove(path)
    }

    companion object {
        private const val DIR_VALID_TIME = 300_000L // 5 minutes
    }
}
