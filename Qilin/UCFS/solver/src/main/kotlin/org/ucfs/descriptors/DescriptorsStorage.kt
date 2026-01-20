package org.ucfs.descriptors

/**
 * Collection of default descriptors
 * @param VertexType - type of vertex in input graph
 */
open class DescriptorsStorage<VertexType> {
    /**
     * Collection of already handled descriptors, accessible via descriptor's hashcode
     */
    private val handledDescriptors = HashSet<Descriptor<VertexType>>()

    private val pendingDescriptors = HashSet<Descriptor<VertexType>>()

    private val descriptorsToHandle = ArrayDeque<Descriptor<VertexType>>()

    private fun isEmpty() = descriptorsToHandle.isEmpty()


    fun addToHandled(descriptor: Descriptor<VertexType>) {
        pendingDescriptors.remove(descriptor)
        handledDescriptors.add(descriptor)
    }

    fun add(descriptor: Descriptor<VertexType>) {
        if (!handledDescriptors.contains(descriptor) && pendingDescriptors.add(descriptor)) {
            descriptorsToHandle.addLast(descriptor)
        }
    }

    /**
     * Gets next descriptor to handle
     * @return default descriptor if there is available one, null otherwise
     */
    fun nextToHandle(): Descriptor<VertexType>? {
        if (!isEmpty()) {
            val descriptor = descriptorsToHandle.removeLast()
            pendingDescriptors.remove(descriptor)
            return descriptor
        }
        return null
    }
}
