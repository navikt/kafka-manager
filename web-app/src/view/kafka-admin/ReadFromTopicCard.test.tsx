import {act, cleanup, fireEvent, render, screen, waitFor} from '@testing-library/react'
import {afterEach, describe, expect, it, vi} from 'vitest'
import {readFromTopic} from '../../api'
import {ReadFromTopicCard} from './ReadFromTopicCard'

vi.mock('../../api', () => ({
    readFromTopic: vi.fn()
}))

vi.mock('../../utils/toast-utils')

describe('ReadFromTopicCard layout', () => {
    afterEach(() => {
        cleanup()
        vi.clearAllMocks()
    })

    it('renders read controls and disables Fetch without a selected topic', () => {
        render(<ReadFromTopicCard selectedTopic={null}/>)

        expect(screen.getByText('Read records from topic')).toBeTruthy()
        expect(screen.getByLabelText('Max records (maximum of records that will be returned, max=100)')).toBeTruthy()
        expect((screen.getByRole('button', {name: 'Fetch'}) as HTMLButtonElement).disabled).toBe(true)
    })
})

describe('ReadFromTopicCard interactions', () => {
    afterEach(() => {
        cleanup()
        vi.useRealTimers()
        vi.clearAllMocks()
    })

    it('reads and displays records from the selected topic', async () => {
        vi.mocked(readFromTopic).mockResolvedValue([
            {
                partition: 0,
                key: 'record-key',
                value: 'record-value',
                timestamp: 0,
                offset: 0,
                headers: []
            }
        ])
        render(<ReadFromTopicCard selectedTopic="aiven-topic"/>)

        fireEvent.click(screen.getByRole('button', {name: 'Fetch'}))

        expect(await screen.findByText('record-value')).toBeTruthy()
        expect(readFromTopic).toHaveBeenCalledWith({
            topicName: 'aiven-topic',
            topicAllPartitions: true,
            topicPartition: 0,
            fromOffset: 0,
            fromEnd: true,
            maxRecords: 50,
            filterText: ''
        })
    })

    it('viser riktig tidsbruk selv om systemklokken stilles under lesing', () => {
        // Arrange
        vi.useFakeTimers()
        vi.mocked(readFromTopic).mockReturnValue(new Promise(() => {}))
        render(<ReadFromTopicCard selectedTopic="aiven-topic"/>)
        fireEvent.click(screen.getByRole('button', {name: 'Fetch'}))

        // Act
        vi.setSystemTime(Date.now() + 60 * 60 * 1000)
        act(() => {
            vi.advanceTimersByTime(1500)
        })

        // Assert
        expect(screen.getByText('1.5s')).toBeTruthy()
    })

    it('lar backend beregne sluttforskyvning per partisjon ved lesing av alle partisjoner', async () => {
        // Arrange
        vi.mocked(readFromTopic).mockResolvedValue([])
        render(<ReadFromTopicCard selectedTopic="aiven-topic"/>)

        // Act
        fireEvent.click(screen.getByRole('button', {name: 'Fetch'}))

        // Assert
        await waitFor(() => expect(readFromTopic).toHaveBeenCalledWith({
            topicName: 'aiven-topic',
            topicAllPartitions: true,
            topicPartition: 0,
            fromOffset: 0,
            fromEnd: true,
            maxRecords: 50,
            filterText: ''
        }))
    })

    it('sender valgt partisjon ved lesing fra slutten', async () => {
        // Arrange
        vi.mocked(readFromTopic).mockResolvedValue([])
        render(<ReadFromTopicCard selectedTopic="aiven-topic"/>)
        fireEvent.click(screen.getByRole('radio', {name: 'Specific'}))
        fireEvent.change(screen.getByLabelText('Topic partition number (first partition starts at 0)'), {
            target: {value: '3'}
        })

        // Act
        fireEvent.click(screen.getByRole('button', {name: 'Fetch'}))

        // Assert
        await waitFor(() => expect(readFromTopic).toHaveBeenCalledWith(expect.objectContaining({
            topicAllPartitions: false,
            topicPartition: 3,
            fromOffset: 0,
            fromEnd: true
        })))
    })

    it.each([
        {mode: 'Beginning', fromOffset: 0},
        {mode: 'Offset', fromOffset: 123}
    ])('beholder lesing fra $mode uten sluttforskyvning', async ({mode, fromOffset}) => {
        // Arrange
        vi.mocked(readFromTopic).mockResolvedValue([])
        render(<ReadFromTopicCard selectedTopic="aiven-topic"/>)
        fireEvent.click(screen.getByRole('radio', {name: mode}))
        if (mode === 'Offset') {
            fireEvent.change(screen.getByLabelText('From offset'), {target: {value: '123'}})
        }

        // Act
        fireEvent.click(screen.getByRole('button', {name: 'Fetch'}))

        // Assert
        await waitFor(() => expect(readFromTopic).toHaveBeenCalledWith(expect.objectContaining({
            topicAllPartitions: true,
            fromOffset,
            fromEnd: false
        })))
    })
})
