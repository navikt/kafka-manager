const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS', 'TRACE'])

function getCookieValue(name: string): string | undefined {
	const prefix = `${name}=`
	const cookie = document.cookie
		.split(';')
		.map((part) => part.trim())
		.find((part) => part.startsWith(prefix))

	return cookie ? decodeURIComponent(cookie.slice(prefix.length)) : undefined
}

async function fetchApi(url: string, options: RequestInit = {}): Promise<Response> {
	const headers = new Headers(options.headers)
	headers.set('Nav-Consumer-Id', 'kafka-manager')
	// Be om JSON som svar. Spring Security bruker også Accept-headeren til å utelate
	// slike kall fra cachen over adresser brukeren skal tilbake til etter innlogging.
	headers.set('Accept', 'application/json')
	const method = (options.method ?? 'GET').toUpperCase()

	if (!SAFE_METHODS.has(method)) {
		const csrfToken = getCookieValue('XSRF-TOKEN')
		if (!csrfToken) {
			throw new Error('CSRF token cookie is missing')
		}
		headers.set('X-XSRF-TOKEN', csrfToken)
	}

	const response = await fetch(url, {
		...options,
		credentials: 'include',
		headers
	})

	// Fetch godtar HTTP-feil, så vi må avvise promise-et selv.
	if (!response.ok) {
		if (response.status === 401) {
			window.location.reload()
		}
		throw new Error(`Request failed with status ${response.status}`)
	}

	return response
}

async function requestJson<T>(url: string, options?: RequestInit): Promise<T> {
	const response = await fetchApi(url, options)
	return response.json()
}

function postJson<T>(url: string, body: object): Promise<T> {
	return requestJson<T>(url, {
		method: 'POST',
		headers: { 'Content-Type': 'application/json' },
		body: JSON.stringify(body)
	})
}

async function postVoid(url: string, body: object): Promise<void> {
	await fetchApi(url, {
		method: 'POST',
		headers: { 'Content-Type': 'application/json' },
		body: JSON.stringify(body)
	})
}

export interface ReadFromTopicRequest {
	topicName: string
	topicAllPartitions: boolean
	topicPartition: number
	maxRecords: number
	fromOffset: number
	fromEnd?: boolean
	filterText?: string
}

export interface GetConsumerOffsetsRequest {
	groupId: string
	topicName: string
}

export interface GetConsumerGroupsRequest {
	topicName: string
}

export interface GetLastRecordOffsetRequest {
	topicName: string
	topicPartition: number
}

export interface GetLastRecordOffsetsRequest {
	topicName: string
}

export interface SetConsumerOffsetRequest {
	topicName: string
	topicPartition: number
	offset: number
	groupId: string
}

export interface KafkaRecord {
	partition: number
	key: string | null
	value: string | null
	timestamp: number
	offset: number
	headers: { name: string; value: string | null }[]
}

export interface TopicPartitionOffset {
	topicName: string
	topicPartition: number
	offset: number
}

export interface AvailableTopic {
	name: string
	supportsRecordDeletion: boolean
}

export interface LastRecordOffsetResponse {
	latestRecordOffset: number
}

export function getAvailableTopics(): Promise<AvailableTopic[]> {
	return requestJson('/api/kafka/available-topics')
}

export function readFromTopic(request: ReadFromTopicRequest): Promise<KafkaRecord[]> {
	return postJson('/api/kafka/read-topic', {
		topicName: request.topicName,
		topicPartition: request.topicPartition,
		topicAllPartitions: request.topicAllPartitions,
		maxRecords: request.maxRecords,
		fromOffset: request.fromOffset,
		fromEnd: request.fromEnd,
		filter: {
			text: request.filterText
		}
	})
}

export function getConsumerOffsets(request: GetConsumerOffsetsRequest): Promise<TopicPartitionOffset[]> {
	return postJson('/api/kafka/get-consumer-offsets', {
		topicName: request.topicName,
		groupId: request.groupId
	})
}

export function getConsumerGroups(request: GetConsumerGroupsRequest): Promise<string[]> {
	return postJson('/api/kafka/get-consumer-groups', {
		topicName: request.topicName
	})
}

export function getLastRecordOffset(request: GetLastRecordOffsetRequest): Promise<LastRecordOffsetResponse> {
	return postJson('/api/kafka/get-last-record-offset', {
		topicName: request.topicName,
		topicPartition: request.topicPartition
	})
}

export function getLastRecordOffsets(request: GetLastRecordOffsetsRequest): Promise<TopicPartitionOffset[]> {
	return postJson('/api/kafka/get-last-record-offsets', {
		topicName: request.topicName
	})
}

export function setConsumerOffset(request: SetConsumerOffsetRequest): Promise<void> {
	return postVoid('/api/kafka/set-consumer-offset', {
		topicName: request.topicName,
		topicPartition: request.topicPartition,
		offset: request.offset,
		groupId: request.groupId
	})
}

export interface DeleteRecordsRequest {
	topicName: string
	topicPartition: number
	beforeOffset: number
}

export function deleteConsumerRecords(request: DeleteRecordsRequest): Promise<void> {
	return postVoid('/api/kafka/delete-records', {
		topicName: request.topicName,
		topicPartition: request.topicPartition,
		beforeOffset: request.beforeOffset
	})
}
